package cn.chainstore.ops.identity;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SessionController {
    private final SessionPasswordService passwords;
    private final SecurityContextLogoutHandler logout = new SecurityContextLogoutHandler();

    SessionController(SessionPasswordService passwords) {
        this.passwords = passwords;
    }

    @GetMapping("/api/csrf")
    CsrfView csrf(CsrfToken token) {
        return new CsrfView(token.getHeaderName(), token.getToken());
    }

    @GetMapping("/api/session")
    AccountView session(@AuthenticationPrincipal(expression = "account") Account account) {
        return new AccountView(account.id(), account.username(), account.displayName(), account.role(),
                account.canManage(), account.mustChangePassword());
    }

    @PostMapping("/api/session/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changePassword(@AuthenticationPrincipal(expression = "account") Account actor,
                        @RequestBody PasswordChange input, Authentication authentication,
                        HttpServletRequest request, HttpServletResponse response) {
        passwords.change(actor, input.currentPassword(), input.newPassword());
        logout.logout(request, response, authentication);
    }

    record CsrfView(String headerName, String token) {
    }

    record AccountView(String id, String username, String displayName, Role role,
                       boolean canManage, boolean mustChangePassword) {
    }

    record PasswordChange(String currentPassword, String newPassword) {
    }
}
