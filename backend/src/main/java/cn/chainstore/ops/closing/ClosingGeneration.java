package cn.chainstore.ops.closing;

import static cn.chainstore.ops.closing.ClosingApi.InspectionType.ROUTINE;

import cn.chainstore.ops.closing.ClosingMapper.PlanRound;
import cn.chainstore.ops.identity.IdentityService;
import cn.chainstore.ops.identity.Store;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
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
        mapper.planTargets().forEach(target -> generatePlan(target.id(), target.organizationId()));
    }

    void generatePlan(String planId) {
        var organizationId = mapper.planOrganization(planId);
        if (organizationId != null) {
            generatePlan(planId, organizationId);
        }
    }

    private void generatePlan(String planId, String organizationId) {
        transactions.executeWithoutResult(status -> {
            // 锁内重读计划、门店和班次，保证营业日、截止时间与派单使用同一组配置。
            identity.lockOrganizationForBusiness(organizationId);
            var plan = mapper.plan(planId);
            if (plan == null) {
                return;
            }
            var store = identity.store(plan.storeId());
            var shift = identity.shift(store.id(), plan.shiftId());
            var rounds = plan.inspectionType() == ROUTINE ? mapper.planRounds(planId) : List.<PlanRound>of();
            var today = identity.businessDate(store, clock.instant());
            for (LocalDate date = plan.nextDate(); !date.isAfter(today)
                    && (plan.endsBefore() == null || date.isBefore(plan.endsBefore())); date = date.plusDays(1)) {
                switch (plan.inspectionType()) {
                    case OPENING -> mapper.generateInspection(UUID.randomUUID().toString(), planId, date, 1, null, null,
                        identity.shiftStartAt(store, date, shift));
                    case CLOSING -> mapper.generateInspection(UUID.randomUUID().toString(), planId, date, 1, null, null,
                        identity.dueAt(store, date, shift));
                    case ROUTINE -> generateRounds(planId, store, date, rounds);
                }
            }
        });
    }

    private void generateRounds(String planId, Store store, LocalDate date, List<PlanRound> rounds) {
        // 同一营业日的全部轮次一起提交，补发时可安全从下一营业日继续。
        for (var round : rounds) {
            var timing = RoutineRounds.timestamps(store, date, round.startsAt(), round.endsAt());
            mapper.generateInspection(UUID.randomUUID().toString(), planId, date, round.roundNumber(), round.name(),
                timing.availableAt(), timing.dueAt());
        }
    }
}
