package cn.chainstore.ops.identity;

import static cn.chainstore.ops.common.ApiException.*;
import static cn.chainstore.ops.identity.AdminApi.*;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AdminService {
    private final AdminMapper admin;
    private final IdentityMapper mapper;
    private final IdentityService identity;
    private final PasswordEncoder passwords;

    AdminService(AdminMapper admin, IdentityMapper mapper, IdentityService identity, PasswordEncoder passwords) {
        this.admin = admin;
        this.mapper = mapper;
        this.identity = identity;
        this.passwords = passwords;
    }

    @Transactional
    public Overview overview(Account actor) {
        requireManagement(actor);
        identity.requireCurrentBusinessActor(actor);
        var organizationId = actor.organizationId();
        var assignments = admin.assignments(organizationId).stream().collect(Collectors.groupingBy(
            AdminMapper.ShiftAssignment::accountId, Collectors.mapping(AdminMapper.ShiftAssignment::shiftId, Collectors.toList())));
        var users = admin.users(organizationId).stream().map(user -> new UserView(user.id(), user.username(),
            user.displayName(), user.role(), user.storeId(), assignments.getOrDefault(user.id(), List.of()),
            user.enabled(), user.canManage(), user.groupId())).toList();
        return new Overview(identity.visibleStores(actor), admin.shifts(organizationId), users, identity.visibleGroups(actor));
    }

    @Transactional
    public void createStore(Account actor, StoreInput input) {
        lockForWrite(actor);
        mapper.insert(toStore(actor, newId(), input));
    }

    @Transactional
    public void updateStore(Account actor, String id, StoreInput input) {
        lockForWrite(actor);
        var previous = identity.requireStore(actor, id);
        var updated = toStore(actor, id, input);
        if (!previous.businessDayStart().equals(updated.businessDayStart())
                && admin.splitsUpcomingInspectionRound(id, updated.businessDayStart())) {
            throw conflict("新营业日切换时间落在巡检轮次内，请先停止该巡检计划");
        }
        mapper.updateById(updated);
    }

    @Transactional
    public void saveGroup(Account actor, String id, GroupInput input) {
        lockForWrite(actor);
        String groupId = id == null ? newId() : identity.requireGroup(actor, id).id();
        String name = input.name().strip();
        if (admin.groupNameTaken(actor.organizationId(), groupId, name)) {
            throw conflict("片区名称已存在");
        }
        if (new HashSet<>(input.storeIds()).size() != input.storeIds().size()) {
            throw badRequest("片区里的门店不能重复");
        }
        for (String storeId : input.storeIds()) {
            Store store = identity.requireStore(actor, storeId);
            String existingGroup = admin.groupOfStore(store.id());
            if (existingGroup != null && !existingGroup.equals(groupId)) {
                throw conflict("门店已属于其他片区，请先在原片区移出");
            }
        }
        // 归组调整和督导业务共用组织锁，同一时刻只会看到一份完整名单。
        if (id == null) {
            admin.insertGroup(actor.organizationId(), groupId, name);
        } else {
            admin.renameGroup(actor.organizationId(), groupId, name);
            admin.clearGroup(groupId);
        }
        input.storeIds().forEach(storeId -> admin.assignStoreGroup(actor.organizationId(), groupId, storeId));
    }

    @Transactional
    public void saveShift(Account actor, String storeId, String id, ShiftInput input) {
        lockForWrite(actor);
        identity.requireStore(actor, storeId);
        if (input.startsAt().equals(input.endsAt())) {
            throw badRequest("上下班时间不能相同");
        }
        var shift = new Shift(id == null ? newId() : id, storeId, input.name().strip(), input.startsAt(), input.endsAt());
        if (id == null) {
            admin.insertShift(shift);
        } else if (admin.updateShift(shift) != 1) {
            throw notFound("班次不存在");
        }
    }

    @Transactional
    public void createUser(Account actor, CreateUser input) {
        requireManagement(actor);
        SessionPasswordService.requireValidPassword(input.password());
        String hash = passwords.encode(input.password());
        lockForWrite(actor);
        boolean canManage = Boolean.TRUE.equals(input.canManage());
        validateAssignment(actor, input.role(), input.storeId(), input.shiftIds(), true, canManage, input.groupId());
        Account user = new Account(newId(), actor.organizationId(), input.storeId(), input.username(), input.displayName().strip(),
            input.role(), true, canManage, true, 0, input.groupId());
        if (admin.insertUser(user, hash) == 0) {
            throw conflict("登录账号已存在");
        }
        saveAssignments(user, input.shiftIds());
    }

    @Transactional
    public void updateUser(Account actor, String id, UpdateUser input) {
        lockForWrite(actor);
        var before = organizationUser(actor, id);
        boolean enabled = input.enabled();
        String storeId = input.storeId();
        validateAssignment(actor, input.role(), storeId, input.shiftIds(), enabled, input.canManage(), input.groupId());
        boolean roleOrStoreChanged = !Objects.equals(storeId, before.storeId()) || before.role() != input.role();
        boolean accessChanged = roleOrStoreChanged || before.enabled() != enabled || before.canManage() != input.canManage()
            || !Objects.equals(before.groupId(), input.groupId());
        if (actor.id().equals(id) && accessChanged) {
            throw conflict("请由其他管理员调整当前登录账号的权限");
        }
        if (before.enabled() && before.canManage() && (!enabled || !input.canManage())
                && !admin.hasOtherEnabledAdministrator(actor.organizationId(), id)) {
            throw conflict("请至少保留一位已启用的管理员");
        }
        if ((roleOrStoreChanged || !enabled) && admin.ownsOpenIssue(id)) {
            throw conflict("该员工仍有未结异常单，请由原店店长处理或转派后再操作");
        }
        if ((roleOrStoreChanged || !enabled) && before.enabled() && before.role() == Role.MANAGER
                && admin.wouldLeaveOpenIssuesWithoutManager(before.storeId(), id)) {
            throw conflict("原门店仍有未结异常单，请先安排其他店长");
        }

        var oldShifts = admin.userShiftIds(id);
        Account after = new Account(id, actor.organizationId(), storeId, before.username(), input.displayName().strip(),
            input.role(), enabled, input.canManage(), before.mustChangePassword(), before.sessionVersion(), input.groupId());
        // 班次外键只保存当前归属，历史业务记录由历史门店关系保留。
        boolean shiftsChanged = roleOrStoreChanged || !new HashSet<>(oldShifts).equals(new HashSet<>(input.shiftIds()));
        if (shiftsChanged) {
            admin.deleteAssignments(id);
        }
        boolean nameChanged = !before.displayName().equals(after.displayName());
        admin.updateUser(after, accessChanged || shiftsChanged || nameChanged ? 1 : 0);
        if (shiftsChanged) {
            saveAssignments(after, input.shiftIds());
        }
        if ((shiftsChanged || !enabled) && oldShifts.stream().anyMatch(admin::hasUncoveredHandover)) {
            throw conflict("该调整会使目标班次无人接手，请先补充班次成员或请店长转派");
        }
    }

    @Transactional
    public void resetPassword(Account actor, String id, String temporaryPassword) {
        requireManagement(actor);
        SessionPasswordService.requireValidPassword(temporaryPassword);
        String hash = passwords.encode(temporaryPassword);
        lockForWrite(actor);
        organizationUser(actor, id);
        if (actor.id().equals(id)) {
            throw badRequest("请通过个人设置修改自己的密码");
        }
        admin.resetPassword(id, actor.organizationId(), hash);
    }

    private void lockForWrite(Account actor) {
        requireManagement(actor);
        identity.requireOrganizationWrite(actor);
    }

    private static void requireManagement(Account actor) {
        if (actor.role() != Role.HQ || !actor.enabled() || !actor.canManage() || actor.mustChangePassword()) {
            throw forbidden("该账号没有门店与用户管理权限");
        }
    }

    private Account organizationUser(Account actor, String id) {
        var user = mapper.findAccount(id);
        if (user == null || !actor.organizationId().equals(user.organizationId())) {
            throw notFound("账号不存在");
        }
        return user;
    }

    private void validateAssignment(Account actor, Role role, String storeId, List<String> shiftIds,
                                    boolean enabled, boolean canManage, String groupId) {
        if (role == Role.SUPERVISOR) {
            if (storeId != null || !shiftIds.isEmpty() || canManage || groupId == null || groupId.isBlank()) {
                throw badRequest("督导仅分配片区，无需分配门店、班次或账号管理权限");
            }
            identity.requireGroup(actor, groupId);
            return;
        }
        if (groupId != null) {
            throw badRequest("只有督导账号可以分配片区");
        }
        if (role == Role.HQ) {
            if (storeId != null || !shiftIds.isEmpty()) {
                throw badRequest("总部账号无需分配门店与班次");
            }
            return;
        }
        if (canManage || storeId == null || storeId.isBlank()) {
            throw badRequest("请选择所属门店，管理权限仅可授予总部账号");
        }
        identity.requireStore(actor, storeId);
        if (role == Role.MANAGER && !shiftIds.isEmpty()) {
            throw badRequest("店长账号无需分配班次");
        }
        if (role == Role.STAFF && enabled && shiftIds.isEmpty()) {
            throw badRequest("请为启用的店员至少分配一个班次");
        }
        if (new HashSet<>(shiftIds).size() != shiftIds.size()) {
            throw badRequest("班次不能重复");
        }
        shiftIds.forEach(shiftId -> identity.shift(storeId, shiftId));
    }

    private void saveAssignments(Account user, List<String> shiftIds) {
        shiftIds.forEach(shiftId -> mapper.seedStaffShift(user.id(), user.storeId(), shiftId));
    }

    private static Store toStore(Account actor, String id, StoreInput input) {
        try {
            String zoneId = ZoneId.of(input.zoneId()).getId();
            return new Store(id, actor.organizationId(), input.name().strip(), zoneId, input.businessDayStart());
        } catch (DateTimeException e) {
            throw badRequest("门店时区无效，请使用 Asia/Shanghai 等时区名称");
        }
    }

    private static String newId() {
        return UUID.randomUUID().toString();
    }
}
