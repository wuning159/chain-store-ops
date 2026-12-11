package cn.chainstore.ops.closing;

import static cn.chainstore.ops.closing.PlanningApi.*;
import static cn.chainstore.ops.common.ApiException.*;

import cn.chainstore.ops.closing.ClosingApi.InspectionType;
import cn.chainstore.ops.closing.PlanningMapper.PlanRow;
import cn.chainstore.ops.closing.PlanningMapper.RoundRow;
import cn.chainstore.ops.closing.PlanningMapper.TemplateHead;
import cn.chainstore.ops.identity.Account;
import cn.chainstore.ops.identity.IdentityService;
import cn.chainstore.ops.identity.Role;
import cn.chainstore.ops.identity.Store;
import cn.chainstore.ops.identity.StoreGroup;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class PlanningService {
    private static final Set<InspectionType> PLAN_TYPES = Set.of(InspectionType.OPENING, InspectionType.CLOSING, InspectionType.ROUTINE);
    private final PlanningMapper mapper;
    private final IdentityService identity;
    private final ClosingGeneration generation;
    private final Clock clock;

    PlanningService(PlanningMapper mapper, IdentityService identity, ClosingGeneration generation, Clock clock) {
        this.mapper = mapper;
        this.identity = identity;
        this.generation = generation;
        this.clock = clock;
    }

    @Transactional
    public Overview overview(Account actor) {
        requireBatchAccess(actor);
        identity.requireCurrentBusinessActor(actor);
        String organizationId = actor.organizationId();
        String groupId = actor.groupId();
        Instant at = clock.instant();
        List<StoreOption> stores = identity.visibleStores(actor).stream()
            .map(store -> new StoreOption(store.id(), store.name(), identity.businessDate(store, at))).toList();
        List<TemplateView> templates = mapper.templates(organizationId).stream()
            .map(row -> new TemplateView(row.id(), row.title(), row.version(), mapper.items(row.id(), row.version()))).toList();
        Map<String, List<RoutineRounds.TimeWindow>> roundsByPlan = mapper.rounds(organizationId, groupId).stream()
            .collect(Collectors.groupingBy(RoundRow::planId, Collectors.mapping(RoundRow::window, Collectors.toList())));
        List<PlanView> plans = mapper.plans(organizationId, groupId).stream()
            .map(plan -> new PlanView(plan, roundsByPlan.getOrDefault(plan.id(), List.of()))).toList();
        List<Exemption> exemptions = stores.stream()
            .flatMap(store -> mapper.exemptions(store.id(), store.businessDate()).stream()).toList();
        return new Overview(stores, mapper.shifts(organizationId, groupId), templates, plans, exemptions,
            identity.visibleGroups(actor));
    }

    @Transactional
    public void createTemplate(Account actor, TemplateInput input) {
        lockForWrite(actor);
        String id = UUID.randomUUID().toString();
        mapper.createTemplate(id, actor.organizationId());
        writeVersion(id, 1, input);
    }

    @Transactional
    public void updateTemplate(Account actor, String id, TemplateInput input) {
        lockForWrite(actor);
        var current = requireVersion(actor, id, null);
        if (input.expectedVersion() == null) {
            throw badRequest("请指定编辑时的模板版本");
        }
        if (current.version() != input.expectedVersion()) {
            throw conflict("模板已更新，请刷新后重新编辑");
        }
        int version = current.version() + 1;
        writeVersion(id, version, input);
        mapper.updateTemplate(id, version);
    }

    @Transactional
    public void createPlan(Account actor, PlanInput input) {
        lockForWrite(actor);
        Instant at = clock.instant();
        createPlan(actor, input, requireVersion(actor, input.templateId(), input.templateVersion()),
            InspectionSchedule.weekdayMask(input), at);
    }

    @Transactional
    public BatchPlanResult createBatch(Account actor, BatchPlanInput batch) {
        StoreGroup group = lockBatchGroup(actor, batch.groupId());
        Instant at = clock.instant();
        Set<String> groupStores = Set.copyOf(group.storeIds());
        Set<String> selected = new HashSet<>();
        PlanInput first = batch.plans().getFirst();
        int weekdayMask = InspectionSchedule.weekdayMask(first);
        TemplateHead version = requireVersion(actor, first.templateId(), first.templateVersion());
        List<PlanResult> results = new ArrayList<>(batch.plans().size());
        for (PlanInput input : batch.plans()) {
            if (!groupStores.contains(input.storeId())) {
                throw notFound("门店不在所选片区");
            }
            if (!selected.add(input.storeId())) {
                throw badRequest("每家门店只能在同一批次选择一次");
            }
            if (!sameBatchSettings(first, input, weekdayMask)) {
                throw badRequest("同一批次须使用相同的模板版本、检查类型、周期和轮次");
            }
            results.add(createPlan(actor, input, version, weekdayMask, at));
        }
        return new BatchPlanResult(results);
    }

    private PlanResult createPlan(Account actor, PlanInput input, TemplateHead version, int weekdayMask, Instant at) {
        Store store = identity.requireStore(actor, input.storeId());
        identity.shift(store.id(), input.shiftId());
        if (!PLAN_TYPES.contains(input.inspectionType())) {
            throw badRequest("该检查类型不能发布计划");
        }
        if (input.inspectionType() != InspectionType.ROUTINE && !input.rounds().isEmpty()) {
            throw badRequest("只有营业中巡检计划可以设置轮次");
        }
        List<RoutineRounds.TimeWindow> rounds = input.inspectionType() == InspectionType.ROUTINE
            ? RoutineRounds.validate(store, input.rounds()) : List.of();
        LocalDate today = identity.businessDate(store, at);
        if (input.startsOn().isBefore(today)) {
            throw badRequest("开始日期不能早于门店当前营业日");
        }
        if (mapper.hasOverlap(input)) {
            throw conflict("该门店班次已有此模板的同类型计划，请先停用原计划或调整开始日期");
        }
        String id = UUID.randomUUID().toString();
        mapper.createPlan(id, input, version.title(), weekdayMask);
        for (int index = 0; index < rounds.size(); index++) {
            mapper.createRound(id, index + 1, rounds.get(index));
        }
        scheduleVersion(id, input.startsOn(), version);
        if (today.equals(input.startsOn())) {
            generation.generatePlan(id, at);
        }
        return new PlanResult(id, store.id(), input.startsOn());
    }

    private static boolean sameBatchSettings(PlanInput first, PlanInput input, int weekdayMask) {
        return first.templateId().equals(input.templateId()) && first.templateVersion().equals(input.templateVersion())
            && first.inspectionType() == input.inspectionType() && first.frequency() == input.frequency()
            && Objects.equals(first.monthDay(), input.monthDay()) && first.rounds().equals(input.rounds())
            && weekdayMask == InspectionSchedule.weekdayMask(input);
    }

    @Transactional
    public void switchVersion(Account actor, String id, int versionNumber) {
        lockForWrite(actor);
        PlanRow plan = requireManagedPlan(actor, id, null);
        TemplateHead version = requireVersion(actor, plan.templateId(), versionNumber);
        switchPlanVersion(actor, plan, version, clock.instant());
    }

    @Transactional
    public BatchPlanResult switchBatchVersion(Account actor, BatchVersionInput batch) {
        StoreGroup group = lockBatchGroup(actor, batch.groupId());
        Instant at = clock.instant();
        TemplateHead version = requireVersion(actor, batch.templateId(), batch.templateVersion());
        Set<String> selected = new HashSet<>();
        List<PlanResult> results = new ArrayList<>(batch.targets().size());
        for (VersionTarget target : batch.targets()) {
            if (!selected.add(target.planId())) {
                throw badRequest("每个计划只能在同一批次选择一次");
            }
            PlanRow plan = requireManagedPlan(actor, target.planId(), group.id());
            if (!plan.templateId().equals(version.id())) {
                throw badRequest("同一批次只能切换同一模板的计划");
            }
            if (plan.version() == version.version()) {
                results.add(new PlanResult(plan.id(), plan.storeId(), plan.revisionStartsOn()));
                continue;
            }
            if (plan.version() != target.expectedVersion() || !plan.revisionStartsOn().equals(target.expectedRevisionStartsOn())) {
                throw conflict("检查计划已更新，请刷新后重新选择");
            }
            results.add(switchPlanVersion(actor, plan, version, at));
        }
        return new BatchPlanResult(results);
    }

    private PlanResult switchPlanVersion(Account actor, PlanRow plan, TemplateHead version, Instant at) {
        LocalDate effectiveOn = nextEffectiveDate(actor, plan, at);
        if (plan.generatedThrough() != null && !effectiveOn.isAfter(plan.generatedThrough())) {
            effectiveOn = plan.generatedThrough().plusDays(1);
        }
        // 门店切换时刻被推迟时，替换尚未生效的预约版本，避免旧预约覆盖新的版本选择。
        if (effectiveOn.isBefore(plan.revisionStartsOn())) {
            effectiveOn = plan.revisionStartsOn();
        }
        if (plan.endsBefore() != null && !effectiveOn.isBefore(plan.endsBefore())) {
            throw conflict("计划已停止下发，无法切换版本");
        }
        scheduleVersion(plan.id(), effectiveOn, version);
        return new PlanResult(plan.id(), plan.storeId(), effectiveOn);
    }

    @Transactional
    public void stopPlan(Account actor, String id) {
        lockForWrite(actor);
        PlanRow plan = requireManagedPlan(actor, id, null);
        if (plan.endsBefore() == null) {
            mapper.stopPlan(id, nextEffectiveDate(actor, plan, clock.instant()));
        }
    }

    @Transactional
    public void saveExemption(Account actor, String storeId, LocalDate date, ExemptionKind kind) {
        lockForWrite(actor);
        Store store = identity.requireStore(actor, storeId);
        if (date.isBefore(identity.businessDate(store, clock.instant()))) {
            throw badRequest("不能修改已过去的营业日");
        }
        mapper.saveExemption(new Exemption(store.id(), date, kind));
    }

    @Transactional
    public void removeExemption(Account actor, String storeId, LocalDate date) {
        lockForWrite(actor);
        Store store = identity.requireStore(actor, storeId);
        // 门店调整时区或切换时间后，已计算的营业日也不能撤销免检。
        if (!date.isAfter(identity.businessDate(store, clock.instant())) || mapper.hasProcessedDate(store.id(), date)) {
            throw badRequest("只能撤销尚未进行派单计算的未来营业日");
        }
        mapper.removeExemption(store.id(), date);
    }

    private void writeVersion(String id, int version, TemplateInput input) {
        mapper.createVersion(new TemplateHead(id, input.title().strip(), version));
        for (int index = 0; index < input.items().size(); index++) {
            mapper.createItem(id, version, index + 1, InspectionItemRules.templateItem(input.items().get(index)));
        }
    }

    private void scheduleVersion(String planId, LocalDate date, TemplateHead version) {
        // 任务生成只读取与营业日匹配的计划版本，模板后续编辑不会改写检查项。
        mapper.copyPlanItems(planId, version);
        mapper.recordRevision(planId, date, version);
    }

    private LocalDate nextEffectiveDate(Account actor, PlanRow plan, Instant at) {
        Store store = identity.requireStore(actor, plan.storeId());
        LocalDate tomorrow = identity.businessDate(store, at).plusDays(1);
        return tomorrow.isAfter(plan.startsOn()) ? tomorrow : plan.startsOn();
    }

    private TemplateHead requireVersion(Account actor, String id, Integer version) {
        var template = mapper.version(actor.organizationId(), id, version);
        if (template == null) {
            throw notFound("模板或指定版本不存在");
        }
        return template;
    }

    private PlanRow requireManagedPlan(Account actor, String id, String groupId) {
        PlanRow plan = mapper.plan(actor.organizationId(), id, groupId);
        if (plan == null) {
            throw notFound("检查计划不存在");
        }
        if (plan.templateId() == null) {
            throw conflict("该计划由演示配置提供，请新建自定义计划");
        }
        return plan;
    }

    private void lockForWrite(Account actor) {
        requireHeadquarters(actor);
        identity.requireOrganizationWrite(actor);
    }

    private StoreGroup lockBatchGroup(Account actor, String groupId) {
        requireBatchAccess(actor);
        identity.requireOrganizationWrite(actor);
        return identity.requireGroup(actor, groupId);
    }

    private static void requireBatchAccess(Account actor) {
        if (actor.role() != Role.HQ && actor.role() != Role.SUPERVISOR) {
            throw forbidden("只有总部和区域督导可以查看检查计划及进行批量操作");
        }
    }

    private static void requireHeadquarters(Account actor) {
        if (actor.role() != Role.HQ) {
            throw forbidden("只有总部账号可以管理检查模板与计划");
        }
    }
}
