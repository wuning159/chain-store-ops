package cn.chainstore.ops.closing;

import cn.chainstore.ops.identity.IdentityService;
import java.time.Clock;
import java.time.LocalDate;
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
            var today = identity.businessDate(store, clock.instant());
            for (LocalDate date = plan.nextDate(); !date.isAfter(today)
                    && (plan.endsBefore() == null || date.isBefore(plan.endsBefore())); date = date.plusDays(1)) {
                var dueAt = switch (plan.inspectionType()) {
                    case OPENING -> identity.shiftStartAt(store, date, shift);
                    case CLOSING -> identity.dueAt(store, date, shift);
                };
                // 唯一键使多个实例重复派单时复用同一营业日的检查。
                mapper.generateInspection(UUID.randomUUID().toString(), planId, date, dueAt);
            }
        });
    }
}
