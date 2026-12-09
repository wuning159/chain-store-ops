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

@Component
@Order(2)
class ClosingGeneration implements ApplicationRunner {
    private static final String GENERATION_INTERVAL = "PT1M";
    private final ClosingMapper mapper;
    private final IdentityService identity;
    private final Clock clock;

    ClosingGeneration(ClosingMapper mapper, IdentityService identity, Clock clock) {
        this.mapper = mapper;
        this.identity = identity;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        generate();
    }

    @Scheduled(initialDelayString = GENERATION_INTERVAL, fixedDelayString = GENERATION_INTERVAL)
    void generate() {
        var now = clock.instant();
        for (var plan : mapper.plans()) {
            var store = identity.store(plan.storeId());
            var shift = identity.shift(store.id(), plan.shiftId());
            var today = identity.businessDate(store, now);
            for (LocalDate date = plan.nextDate(); !date.isAfter(today); date = date.plusDays(1)) {
                // 派单和检查项快照在一条 SQL 中生成，重启或多实例并发时复用已存在的任务。
                mapper.generateInspection(UUID.randomUUID().toString(), plan.id(), date, identity.dueAt(store, date, shift));
            }
        }
    }
}
