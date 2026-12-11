package cn.chainstore.ops.closing;

import static cn.chainstore.ops.closing.ClosingApi.*;

import cn.chainstore.ops.identity.Account;
import jakarta.validation.Valid;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
class ClosingController {
    private final ClosingService service;

    ClosingController(ClosingService service) {
        this.service = service;
    }

    @GetMapping("/workspace")
    Workspace workspace(@AuthenticationPrincipal(expression = "account") Account actor,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate businessDate) {
        return service.workspace(actor, businessDate);
    }

    @GetMapping("/spot-inspections/options")
    SpotOptions spotOptions(@AuthenticationPrincipal(expression = "account") Account actor, @RequestParam String storeId) {
        return service.spotOptions(actor, storeId);
    }

    @PostMapping("/spot-inspections")
    InspectionDetail startSpot(@AuthenticationPrincipal(expression = "account") Account actor,
                               @Valid @RequestBody SpotRequest request) {
        return service.startSpot(actor, request);
    }

    @GetMapping("/inspections/{id}")
    InspectionDetail inspection(@AuthenticationPrincipal(expression = "account") Account actor, @PathVariable String id) {
        return service.inspection(actor, id);
    }

    @PostMapping("/inspections/{id}/submit")
    InspectionDetail submit(@AuthenticationPrincipal(expression = "account") Account actor, @PathVariable String id,
                            @Valid @RequestBody InspectionSubmission request) {
        return service.submitInspection(actor, id, request);
    }

    @GetMapping("/issues/{id}")
    IssueDetail issue(@AuthenticationPrincipal(expression = "account") Account actor, @PathVariable String id) {
        return service.issue(actor, id);
    }

    @GetMapping("/issues/report-targets")
    ReportTargets reportTargets(@AuthenticationPrincipal(expression = "account") Account actor) {
        return service.reportTargets(actor);
    }

    @PostMapping("/issues/reports")
    IssueDetail report(@AuthenticationPrincipal(expression = "account") Account actor,
                       @Valid @RequestBody ReportRequest request) {
        return service.report(actor, request);
    }

    @PostMapping("/issues/{id}/handovers")
    IssueDetail requestHandover(@AuthenticationPrincipal(expression = "account") Account actor, @PathVariable String id,
                                @Valid @RequestBody HandoverRequest request) {
        return service.requestHandover(actor, id, request);
    }

    @PostMapping("/issues/{id}/handovers/{handoverId}/accept")
    IssueDetail accept(@AuthenticationPrincipal(expression = "account") Account actor, @PathVariable String id,
                       @PathVariable String handoverId) {
        return service.acceptHandover(actor, id, handoverId);
    }

    @PostMapping("/issues/{id}/reassignments")
    IssueDetail reassign(@AuthenticationPrincipal(expression = "account") Account actor, @PathVariable String id,
                         @Valid @RequestBody ReassignmentRequest request) {
        return service.reassign(actor, id, request);
    }

    @PostMapping("/issues/{id}/follow-ups")
    IssueDetail followUp(@AuthenticationPrincipal(expression = "account") Account actor, @PathVariable String id,
                        @Valid @RequestBody FollowUpRequest request) {
        return service.followUp(actor, id, request);
    }

    @PostMapping("/issues/{id}/attempts")
    IssueDetail fix(@AuthenticationPrincipal(expression = "account") Account actor, @PathVariable String id,
                    @Valid @RequestBody FixRequest request) {
        return service.submitFix(actor, id, request);
    }

    @PostMapping("/issues/{id}/attempts/{attemptId}/review")
    IssueDetail review(@AuthenticationPrincipal(expression = "account") Account actor, @PathVariable String id,
                       @PathVariable String attemptId, @Valid @RequestBody ReviewRequest request) {
        return service.review(actor, id, attemptId, request);
    }
}
