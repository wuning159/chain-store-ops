package cn.chainstore.ops.identity;

import cn.chainstore.ops.common.ApiException;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

@Service
public class IdentityService {
    private final IdentityMapper mapper;

    IdentityService(IdentityMapper mapper) {
        this.mapper = mapper;
    }

    /** 在业务写事务中获取共享锁，并复核登录后的账号、权限和门店状态。 */
    public void requireCurrentBusinessActor(Account actor) {
        mapper.lockOrganizationForBusiness(actor.organizationId());
        requireCurrentAccount(actor);
    }

    /** 修改账号或派单规则时，和同组织正在执行的业务写入互斥。 */
    public void requireOrganizationWrite(Account actor) {
        mapper.lockOrganizationForWrite(actor.organizationId());
        requireCurrentAccount(actor);
    }

    private void requireCurrentAccount(Account actor) {
        if (!actor.enabled() || !actor.equals(mapper.findAccount(actor.id()))) {
            throw ApiException.unauthorized("账号已变更，请重新登录");
        }
        if (actor.mustChangePassword()) {
            throw ApiException.forbidden("请先修改初始密码");
        }
    }

    public Store requireStore(Account account, String storeId) {
        Store store = store(storeId);
        if (!account.organizationId().equals(store.organizationId())
                || (account.role() != Role.HQ && !storeId.equals(account.storeId()))) {
            throw ApiException.notFound("门店不存在");
        }
        return store;
    }

    /** 供已从数据库取得门店标识的后台派单任务加载门店配置。 */
    public Store store(String storeId) {
        Store store = mapper.selectById(storeId);
        if (store == null) {
            throw ApiException.notFound("门店不存在");
        }
        return store;
    }

    /** 后台派单事务与总部配置修改共用同一组织锁。 */
    public void lockOrganizationForBusiness(String organizationId) {
        mapper.lockOrganizationForBusiness(organizationId);
    }

    public List<Store> visibleStores(Account account) {
        return mapper.selectList(Wrappers.<Store>query()
                .eq("organization_id", account.organizationId())
                .eq(account.role() != Role.HQ, "id", account.storeId())
                .orderByAsc("name", "id"));
    }

    public Shift shift(String storeId, String shiftId) {
        Shift shift = mapper.findShift(storeId, shiftId);
        if (shift == null) {
            throw ApiException.notFound("班次不存在");
        }
        return shift;
    }

    public List<Shift> handoverShifts(String storeId, String currentShiftId, String assigneeId) {
        return mapper.handoverShifts(storeId, currentShiftId, assigneeId);
    }

    public boolean isAssignedToShift(Account account, String storeId, String shiftId) {
        // 交接依据目标班次资格，允许目标班次员工提前到店接手。
        return account.role() == Role.STAFF && storeId.equals(account.storeId())
                && mapper.hasShift(account.id(), storeId, shiftId);
    }

    public LocalDate businessDate(Store store, Instant at) {
        ZonedDateTime local = at.atZone(ZoneId.of(store.zoneId()));
        LocalDate date = local.toLocalDate();
        // 将切换时间固定到一个时刻，避免夏令时回拨后营业日倒退。
        Instant cutoff = date.atTime(store.businessDayStart()).atZone(local.getZone()).toInstant();
        return at.isBefore(cutoff) ? date.minusDays(1) : date;
    }

    public OffsetDateTime dueAt(Store store, LocalDate businessDate, Shift shift) {
        LocalDate startsOn = shiftStartDate(store, businessDate, shift);
        LocalDate endsOn = shift.endsAt().isAfter(shift.startsAt()) ? startsOn : startsOn.plusDays(1);
        return endsOn.atTime(shift.endsAt()).atZone(ZoneId.of(store.zoneId())).toOffsetDateTime();
    }

    public OffsetDateTime shiftStartAt(Store store, LocalDate businessDate, Shift shift) {
        return shiftStartDate(store, businessDate, shift).atTime(shift.startsAt())
                .atZone(ZoneId.of(store.zoneId())).toOffsetDateTime();
    }

    private static LocalDate shiftStartDate(Store store, LocalDate businessDate, Shift shift) {
        return shift.startsAt().isBefore(store.businessDayStart()) ? businessDate.plusDays(1) : businessDate;
    }
}
