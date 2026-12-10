package cn.chainstore.ops.identity;

import cn.chainstore.ops.common.ApiException;
import java.nio.charset.StandardCharsets;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class SessionPasswordService {
    private static final int MIN_PASSWORD_LENGTH = 10;
    private static final int BCRYPT_MAX_BYTES = 72;
    private final IdentityMapper mapper;
    private final PasswordEncoder encoder;

    SessionPasswordService(IdentityMapper mapper, PasswordEncoder encoder) {
        this.mapper = mapper;
        this.encoder = encoder;
    }

    @Transactional
    public void change(Account actor, String currentPassword, String newPassword) {
        requireValidPassword(newPassword);
        // 管理员调整账号和重置密码时持有排他锁，避免覆盖并发的账号变更。
        mapper.lockOrganizationForBusiness(actor.organizationId());
        var credentials = mapper.findCredentials(actor.username());
        if (!actor.enabled() || credentials == null || !actor.equals(credentials.account())) {
            throw ApiException.unauthorized("账号已变更，请重新登录");
        }
        if (currentPassword == null || exceedsBcryptLimit(currentPassword)
                || !encoder.matches(currentPassword, credentials.passwordHash())) {
            throw ApiException.badRequest("当前密码不正确");
        }
        if (currentPassword.equals(newPassword)) {
            throw ApiException.badRequest("新密码需要与当前密码不同");
        }
        if (mapper.changePassword(actor.id(), actor.sessionVersion(), encoder.encode(newPassword)) != 1) {
            throw ApiException.unauthorized("密码已变更，请重新登录");
        }
    }

    static void requireValidPassword(String password) {
        if (password == null || password.isBlank() || password.codePointCount(0, password.length()) < MIN_PASSWORD_LENGTH
                || exceedsBcryptLimit(password)) {
            throw ApiException.badRequest("密码至少 10 个字符且不得超过 72 字节");
        }
    }

    private static boolean exceedsBcryptLimit(String value) {
        return value.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES;
    }
}
