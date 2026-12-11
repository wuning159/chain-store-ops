package cn.chainstore.ops.closing;

import static cn.chainstore.ops.closing.PlanningApi.*;

import cn.chainstore.ops.identity.Account;
import jakarta.validation.Valid;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/planning")
class PlanningController {
    private static final String EXEMPTION = "/stores/{storeId}/exemptions/{businessDate}";
    private final PlanningService service;

    PlanningController(PlanningService service) {
        this.service = service;
    }

    @GetMapping
    Overview overview(@AuthenticationPrincipal(expression = "account") Account actor) {
        return service.overview(actor);
    }

    @PostMapping("/templates")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void createTemplate(@AuthenticationPrincipal(expression = "account") Account actor,
                        @Valid @RequestBody TemplateInput input) {
        service.createTemplate(actor, input);
    }

    @PutMapping("/templates/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void updateTemplate(@AuthenticationPrincipal(expression = "account") Account actor, @PathVariable String id,
                        @Valid @RequestBody TemplateInput input) {
        service.updateTemplate(actor, id, input);
    }

    @PostMapping("/plans")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void publishPlan(@AuthenticationPrincipal(expression = "account") Account actor,
                     @Valid @RequestBody PlanInput input) {
        service.createPlan(actor, input);
    }

    @PostMapping("/plans/batch")
    BatchPlanResult publishBatch(@AuthenticationPrincipal(expression = "account") Account actor,
                                 @Valid @RequestBody BatchPlanInput input) {
        return service.createBatch(actor, input);
    }

    @PutMapping("/plans/batch/version")
    BatchPlanResult switchBatchVersion(@AuthenticationPrincipal(expression = "account") Account actor,
                                       @Valid @RequestBody BatchVersionInput input) {
        return service.switchBatchVersion(actor, input);
    }

    @PutMapping("/plans/{id}/version")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void switchVersion(@AuthenticationPrincipal(expression = "account") Account actor, @PathVariable String id,
                       @Valid @RequestBody VersionInput input) {
        service.switchVersion(actor, id, input.templateVersion());
    }

    @PostMapping("/plans/{id}/stop")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void stopPlan(@AuthenticationPrincipal(expression = "account") Account actor, @PathVariable String id) {
        service.stopPlan(actor, id);
    }

    @PutMapping(EXEMPTION)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void saveExemption(@AuthenticationPrincipal(expression = "account") Account actor, @PathVariable String storeId,
                       @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate businessDate,
                       @Valid @RequestBody ExemptionInput input) {
        service.saveExemption(actor, storeId, businessDate, input.kind());
    }

    @DeleteMapping(EXEMPTION)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeExemption(@AuthenticationPrincipal(expression = "account") Account actor, @PathVariable String storeId,
                         @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate businessDate) {
        service.removeExemption(actor, storeId, businessDate);
    }
}
