package cn.chainstore.ops.identity;

import static cn.chainstore.ops.identity.AdminApi.USERNAME_PATTERN;

import java.util.UUID;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("!demo")
@Order(0)
class InitialAdministrator implements ApplicationRunner {
    private static final String ORGANIZATION_ID = "org-default";
    private static final String DEFAULT_ORGANIZATION_NAME = "巡班总部";
    private static final String USERNAME_KEY = "CHAINSTORE_BOOTSTRAP_USERNAME";
    private static final String PASSWORD_KEY = "CHAINSTORE_BOOTSTRAP_PASSWORD";
    private final IdentityMapper mapper;
    private final AdminMapper admin;
    private final Environment environment;
    private final PasswordEncoder passwords;

    InitialAdministrator(IdentityMapper mapper, AdminMapper admin, Environment environment, PasswordEncoder passwords) {
        this.mapper = mapper;
        this.admin = admin;
        this.environment = environment;
        this.passwords = passwords;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        String username = environment.getProperty(USERNAME_KEY);
        String password = environment.getProperty(PASSWORD_KEY);
        if (username == null && password == null) {
            return;
        }
        mapper.seedOrganization(ORGANIZATION_ID, environment.getProperty("CHAINSTORE_BOOTSTRAP_ORGANIZATION", DEFAULT_ORGANIZATION_NAME));
        mapper.lockOrganizationForWrite(ORGANIZATION_ID);
        // 重启或滚动发布时保留既有管理员的密码与权限。
        if (admin.hasAdministrator(ORGANIZATION_ID)) {
            return;
        }
        if (username == null || !username.matches(USERNAME_PATTERN)) {
            throw new IllegalStateException("请通过 " + USERNAME_KEY + " 设置合法的初始管理员账号");
        }
        SessionPasswordService.requireValidPassword(password);
        var account = new Account(UUID.randomUUID().toString(), ORGANIZATION_ID, null, username,
            "系统管理员", Role.HQ, true, true, true, 0);
        if (admin.insertUser(account, passwords.encode(password)) != 1) {
            throw new IllegalStateException("初始管理员账号已存在，请检查 " + USERNAME_KEY);
        }
    }
}
