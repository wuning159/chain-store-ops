package cn.chainstore.ops.closing;

import cn.chainstore.ops.closing.ClosingApi.IssueStatus;
import cn.chainstore.ops.closing.FollowUpApi.Board;
import cn.chainstore.ops.identity.Account;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class FollowUpController {
    private final FollowUpService service;

    FollowUpController(FollowUpService service) {
        this.service = service;
    }

    @GetMapping("/api/follow-up")
    Board board(@AuthenticationPrincipal(expression = "account") Account actor,
                @RequestParam(required = false) String storeId, @RequestParam(required = false) IssueStatus status,
                @RequestParam(defaultValue = "false") boolean overdueOnly, @RequestParam(defaultValue = "1") int page) {
        return service.board(actor, storeId, status, overdueOnly, page);
    }
}
