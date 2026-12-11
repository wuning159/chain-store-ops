package cn.chainstore.ops.closing;

import static cn.chainstore.ops.closing.IssueArchiveApi.*;

import cn.chainstore.ops.identity.Account;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/issue-archive")
class IssueArchiveController {
    private final IssueArchiveService service;

    IssueArchiveController(IssueArchiveService service) {
        this.service = service;
    }

    @GetMapping
    Archive archive(@AuthenticationPrincipal(expression = "account") Account actor,
                    @Valid @ModelAttribute Search search) {
        return service.archive(actor, search);
    }

    @PostMapping("/report")
    ResponseEntity<Report> report(@AuthenticationPrincipal(expression = "account") Account actor,
                                  @Valid @RequestBody ReportRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.report(actor, request.issueIds()));
    }
}
