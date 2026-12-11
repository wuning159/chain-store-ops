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
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class PlanningService {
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
        requireHeadquarters(actor);
        identity.requireCurrentBusinessActor(actor);
        Instant at = clock.instant();
        List<StoreOption> stores = identity.visibleStores(actor).stream()
            .map(store -> new StoreOption(store.id(), store.name(), identity.businessDate(store, at))).toList();
        List<TemplateView> templates = mapper.templates(actor.organizationId()).stream()
            .map(row -> new TemplateView(row.id(), row.title(), row.version(), mapper.items(row.id(), row.version()))).toList();
        Map<String, List<RoutineRounds.TimeWindow>> roundsByPlan = mapper.rounds(actor.organizationId()).stream()
            .collect(Collectors.groupingBy(RoundRow::planId, Collectors.mapping(RoundRow::window, Collectors.toList())));
        List<PlanView> plans = mapper.plans(actor.organizationId()).stream()
            .map(plan -> new PlanView(plan, roundsByPlan.getOrDefault(plan.id(), List.of()))).toList();
        List<Exemption> exemptions = stores.stream()
            .flatMap(store -> mapper.exemptions(store.id(), store.businessDate()).stream()).toList();
        return new Overview(stores, mapper.shifts(actor.organizationId()), templates, plans, exemptions);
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
        Store store = identity.requireStore(actor, input.storeId());
        identity.shift(store.id(), input.shiftId());
        if (input.inspectionType() != InspectionType.ROUTINE && !input.rounds().isEmpty()) {
            throw badRequest("只有营业中巡检计划可以设置轮次");
        }
        List<RoutineRounds.TimeWindow> rounds = input.inspectionType() == InspectionType.ROUTINE
            ? RoutineRounds.validate(store, input.rounds()) : List.of();
        LocalDate today = identity.businessDate(store, clock.instant());
        if (input.startsOn().isBefore(today)) {
            throw badRequest("开始日期不能早于门店当前营业日");
        }
        int weekdayMask = InspectionSchedule.weekdayMask(input);
        TemplateHead version = requireVersion(actor, input.templateId(), input.templateVersion());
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
            generation.generatePlan(id);
        }
    }

    @Transactional
    public void switchVersion(Account actor, String id, int versionNumber) {
        lockForWrite(actor);
        var plan = requireManagedPlan(actor, id);
        var effectiveOn = nextEffectiveDate(actor, plan);
        if (plan.endsBefore() != null && !effectiveOn.isBefore(plan.endsBefore())) {
            throw conflict("计划已停止下发，无法切换版本");
        }
        var version = requireVersion(actor, plan.templateId(), versionNumber);
        scheduleVersion(id, effectiveOn, version);
    }

    @Transactional
    public void stopPlan(Account actor, String id) {
        lockForWrite(actor);
        var plan = requireManagedPlan(actor, id);
        if (plan.endsBefore() == null) {
            mapper.stopPlan(id, nextEffectiveDate(actor, plan));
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
            var item = input.items().get(index);
            mapper.createItem(id, version, index + 1, new TemplateItem(item.title().strip(), item.area().strip(),
                item.createsIssue(), item.requiresPhotoOnFailure()));
        }
    }

    private void scheduleVersion(String planId, LocalDate date, TemplateHead version) {
        // 任务生成只读取与营业日匹配的计划版本，模板后续编辑不会改写检查项。
        mapper.copyPlanItems(planId, version);
        mapper.recordRevision(planId, date, version);
    }

    private LocalDate nextEffectiveDate(Account actor, PlanRow plan) {
        var store = identity.requireStore(actor, plan.storeId());
        var tomorrow = identity.businessDate(store, clock.instant()).plusDays(1);
        return tomorrow.isAfter(plan.startsOn()) ? tomorrow : plan.startsOn();
    }

    private TemplateHead requireVersion(Account actor, String id, Integer version) {
        var template = mapper.version(actor.organizationId(), id, version);
        if (template == null) {
            throw notFound("模板或指定版本不存在");
        }
        return template;
    }

    private PlanRow requireManagedPlan(Account actor, String id) {
        var plan = mapper.plan(actor.organizationId(), id);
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

    private static void requireHeadquarters(Account actor) {
        if (actor.role() != Role.HQ) {
            throw forbidden("只有总部账号可以管理检查模板与计划");
        }
    }
}
