package cn.chainstore.ops.closing;

import cn.chainstore.ops.identity.DemoIdentity;
import cn.chainstore.ops.identity.IdentityService;
import java.time.Clock;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("demo")
@Order(1)
class DemoClosingPlan implements ApplicationRunner {
    private static final String PLAN_ID = "north-street-closing";
    private final ClosingMapper mapper;
    private final IdentityService identity;
    private final Clock clock;

    DemoClosingPlan(ClosingMapper mapper, IdentityService identity, Clock clock) {
        this.mapper = mapper;
        this.identity = identity;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        var store = identity.store(DemoIdentity.STORE_ID);
        var today = identity.businessDate(store, clock.instant());
        mapper.insertDemoPlan(PLAN_ID, store.id(), DemoIdentity.NIGHT_SHIFT_ID, today);
        mapper.insertDemoItems(PLAN_ID);
    }
}
