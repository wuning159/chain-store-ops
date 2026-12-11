package cn.chainstore.ops.closing;

import static cn.chainstore.ops.closing.ClosingApi.InspectionType.ROUTINE;

import cn.chainstore.ops.closing.ClosingMapper.Plan;
import cn.chainstore.ops.closing.ClosingMapper.PlanRound;
import cn.chainstore.ops.identity.IdentityService;
import cn.chainstore.ops.identity.Shift;
import cn.chainstore.ops.identity.Store;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@Order(2)
class ClosingGeneration implements ApplicationRunner {
    private static final String GENERATION_INTERVAL = "PT1M";
    private final ClosingMapper mapper;
    private final IdentityService identity;
    private final Clock clock;
    private final TransactionTemplate transactions;

    ClosingGeneration(ClosingMapper mapper, IdentityService identity, Clock clock, PlatformTransactionManager manager) {
        this.mapper = mapper;
        this.identity = identity;
        this.clock = clock;
        this.transactions = new TransactionTemplate(manager);
    }

    @Override
    public void run(ApplicationArguments args) {
        generate();
    }

    @Scheduled(initialDelayString = GENERATION_INTERVAL, fixedDelayString = GENERATION_INTERVAL)
    void generate() {
        mapper.planTargets().forEach(target -> generatePlan(target.id(), target.organizationId(), clock::instant));
    }

    void generatePlan(String planId, Instant at) {
        String organizationId = mapper.planOrganization(planId);
        if (organizationId != null) {
            generatePlan(planId, organizationId, () -> at);
        }
    }

    private void generatePlan(String planId, String organizationId, Supplier<Instant> clockAt) {
        transactions.executeWithoutResult(status -> {
            // 组织锁保护门店配置和免检日，计划行锁让并发补派按同一进度继续。
            identity.lockOrganizationForBusiness(organizationId);
            Plan plan = mapper.lockPlan(planId);
            if (plan == null) {
                return;
            }
            Store store = identity.store(plan.storeId());
            LocalDate today = identity.businessDate(store, clockAt.get());
            LocalDate through = plan.endsBefore() != null && !plan.endsBefore().isAfter(today)
                ? plan.endsBefore().minusDays(1) : today;
            if (plan.nextDate().isAfter(through)) {
                return;
            }
            Shift shift = identity.shift(store.id(), plan.shiftId());
            List<PlanRound> rounds = plan.inspectionType() == ROUTINE ? mapper.planRounds(planId) : List.of();
            Set<LocalDate> exemptions = Set.copyOf(mapper.exemptionDates(store.id(), plan.nextDate(), through));
            for (LocalDate date = plan.nextDate(); !date.isAfter(through); date = date.plusDays(1)) {
                if (exemptions.contains(date)
                        || !InspectionSchedule.matches(plan.frequency(), plan.weekdayMask(), plan.monthDay(), date)) {
                    continue;
                }
                switch (plan.inspectionType()) {
                    case OPENING -> generateInspection(planId, date, 1, null, null,
                        identity.shiftStartAt(store, date, shift));
                    case CLOSING -> generateInspection(planId, date, 1, null, null,
                        identity.dueAt(store, date, shift));
                    case ROUTINE -> generateRounds(planId, store, date, rounds);
                }
            }
            // 无任务的日期也保存进度，重启后无需反复检查已跳过的日期。
            mapper.markGeneratedThrough(planId, through);
        });
    }

    private void generateRounds(String planId, Store store, LocalDate date, List<PlanRound> rounds) {
        // 同一营业日的全部轮次一起提交，补发时可安全从下一营业日继续。
        for (PlanRound round : rounds) {
            RoutineRounds.Timestamps timing = RoutineRounds.timestamps(store, date, round.startsAt(), round.endsAt());
            generateInspection(planId, date, round.roundNumber(), round.name(), timing.availableAt(), timing.dueAt());
        }
    }

    private void generateInspection(String planId, LocalDate date, int roundNumber, String roundName,
                                    OffsetDateTime availableAt, OffsetDateTime dueAt) {
        if (mapper.generateInspection(UUID.randomUUID().toString(), planId, date, roundNumber, roundName,
                availableAt, dueAt) == 0) {
            // 应派任务缺少有效快照时回滚整次补派，避免推进进度后永久漏单。
            throw new IllegalStateException("检查计划 %s 无法生成 %s 第 %d 轮".formatted(planId, date, roundNumber));
        }
    }
}
