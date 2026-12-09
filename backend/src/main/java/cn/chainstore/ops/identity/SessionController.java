package cn.chainstore.ops.identity;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SessionController {
    @GetMapping("/api/csrf")
    CsrfView csrf(CsrfToken token) {
        return new CsrfView(token.getHeaderName(), token.getToken());
    }

    @GetMapping("/api/session")
    AccountView session(@AuthenticationPrincipal(expression = "account") Account account) {
        return new AccountView(account.id(), account.username(), account.displayName(), account.role());
    }

    record CsrfView(String headerName, String token) {
    }

    record AccountView(String id, String username, String displayName, Role role) {
    }
}
