package cn.chainstore.ops.identity;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalTime;

@Component
@Profile("demo")
@Order(0)
public class DemoIdentity implements ApplicationRunner {
    public static final String STORE_ID = "north-street";
    public static final String NIGHT_SHIFT_ID = "night-shift";
    public static final String MORNING_SHIFT_ID = "morning-shift";
    private static final String ORGANIZATION_ID = "org-demo";

    private final IdentityMapper mapper;
    private final PasswordEncoder passwordEncoder;
    private final Environment environment;

    DemoIdentity(IdentityMapper mapper, PasswordEncoder passwordEncoder, Environment environment) {
        this.mapper = mapper;
        this.passwordEncoder = passwordEncoder;
        this.environment = environment;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        String password = environment.getRequiredProperty("CHAINSTORE_DEMO_PASSWORD");
        if (password.isBlank()) {
            throw new IllegalStateException("请为演示账户配置非空的 CHAINSTORE_DEMO_PASSWORD");
        }

        mapper.seedOrganization(ORGANIZATION_ID, "演示总部");
        mapper.lockOrganizationForWrite(ORGANIZATION_ID);
        mapper.seedStore(new Store(STORE_ID, ORGANIZATION_ID, "北街店", "Asia/Shanghai", LocalTime.of(6, 0)));
        mapper.seedShift(new Shift(NIGHT_SHIFT_ID, STORE_ID, "夜班", LocalTime.of(17, 0), LocalTime.of(0, 30)));
        mapper.seedShift(new Shift(MORNING_SHIFT_ID, STORE_ID, "早班", LocalTime.of(7, 0), LocalTime.of(15, 0)));

        seedAccount("hq", "总部运营", Role.HQ, null, null, password);
        seedAccount("manager", "北街店店长", Role.MANAGER, STORE_ID, null, password);
        seedAccount("night", "夜班店员", Role.STAFF, STORE_ID, NIGHT_SHIFT_ID, password);
        seedAccount("morning", "早班店员", Role.STAFF, STORE_ID, MORNING_SHIFT_ID, password);
    }

    private void seedAccount(String username, String displayName, Role role, String storeId, String shiftId, String password) {
        // 首次启动时分配演示班次，后续重启保留管理员调整后的账号配置。
        if (mapper.findAccount(username) != null) {
            return;
        }
        mapper.seedAccount(new Account(username, ORGANIZATION_ID, storeId, username, displayName, role,
                true, role == Role.HQ, false, 0),
                passwordEncoder.encode(password));
        if (shiftId != null) {
            mapper.seedStaffShift(username, storeId, shiftId);
        }
    }
}
