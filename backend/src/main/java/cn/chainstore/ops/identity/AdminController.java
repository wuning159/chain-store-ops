package cn.chainstore.ops.identity;

import static cn.chainstore.ops.identity.AdminApi.*;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin")
class AdminController {
    private final AdminService service;

    AdminController(AdminService service) {
        this.service = service;
    }

    @GetMapping
    Overview overview(@AuthenticationPrincipal(expression = "account") Account actor) {
        return service.overview(actor);
    }

    @PostMapping("/stores")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void createStore(@AuthenticationPrincipal(expression = "account") Account actor, @Valid @RequestBody StoreInput input) {
        service.createStore(actor, input);
    }

    @PutMapping("/stores/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void updateStore(@AuthenticationPrincipal(expression = "account") Account actor, @PathVariable String id,
                     @Valid @RequestBody StoreInput input) {
        service.updateStore(actor, id, input);
    }

    @PostMapping("/store-groups")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void createGroup(@AuthenticationPrincipal(expression = "account") Account actor, @Valid @RequestBody GroupInput input) {
        service.saveGroup(actor, null, input);
    }

    @PutMapping("/store-groups/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void updateGroup(@AuthenticationPrincipal(expression = "account") Account actor, @PathVariable String id,
                     @Valid @RequestBody GroupInput input) {
        service.saveGroup(actor, id, input);
    }

    @PostMapping("/stores/{id}/shifts")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void createShift(@AuthenticationPrincipal(expression = "account") Account actor, @PathVariable String id,
                     @Valid @RequestBody ShiftInput input) {
        service.saveShift(actor, id, null, input);
    }

    @PutMapping("/stores/{id}/shifts/{shiftId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void updateShift(@AuthenticationPrincipal(expression = "account") Account actor, @PathVariable String id,
                     @PathVariable String shiftId, @Valid @RequestBody ShiftInput input) {
        service.saveShift(actor, id, shiftId, input);
    }

    @PostMapping("/users")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void createUser(@AuthenticationPrincipal(expression = "account") Account actor, @Valid @RequestBody CreateUser input) {
        service.createUser(actor, input);
    }

    @PutMapping("/users/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void updateUser(@AuthenticationPrincipal(expression = "account") Account actor, @PathVariable String id,
                    @Valid @RequestBody UpdateUser input) {
        service.updateUser(actor, id, input);
    }

    @PostMapping("/users/{id}/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void resetPassword(@AuthenticationPrincipal(expression = "account") Account actor, @PathVariable String id,
                       @Valid @RequestBody ResetPassword input) {
        service.resetPassword(actor, id, input.password());
    }
}
