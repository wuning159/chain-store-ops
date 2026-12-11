package cn.chainstore.ops.notification;

import static cn.chainstore.ops.notification.NotificationApi.*;

import cn.chainstore.ops.identity.Account;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/notifications")
class NotificationController {
    private final NotificationService service;

    NotificationController(NotificationService service) {
        this.service = service;
    }

    @GetMapping
    Inbox inbox(@AuthenticationPrincipal(expression = "account") Account actor,
                @RequestParam(defaultValue = "false") boolean unreadOnly, @RequestParam(defaultValue = "1") int page) {
        return service.inbox(actor, unreadOnly, page);
    }

    @GetMapping("/unread-count")
    UnreadCount unreadCount(@AuthenticationPrincipal(expression = "account") Account actor) {
        return new UnreadCount(service.unreadCount(actor));
    }

    @PostMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void read(@AuthenticationPrincipal(expression = "account") Account actor, @PathVariable long id) {
        service.read(actor, id);
    }

    @PostMapping("/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void readAll(@AuthenticationPrincipal(expression = "account") Account actor) {
        service.readAll(actor);
    }
}
