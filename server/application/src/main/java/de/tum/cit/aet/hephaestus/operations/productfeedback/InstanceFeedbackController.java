package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.sessions.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FeedbackDTOs.FeedbackRequestDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnServerRole
@RequestMapping("/product-feedback")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class InstanceFeedbackController {
    private final FeedbackService service;

    @RateLimited(RateLimit.START_WORK)
    @PostMapping
    @Operation(operationId = "submitInstanceProductFeedback", summary = "Send instance-scoped product feedback")
    public FilingDTOs.FeedbackReceiptDTO feedback(@Valid @RequestBody FeedbackRequestDTO request) {
        return service.add(
                request,
                CurrentAccount.requireId(),
                null,
                CurrentAccount.roles().contains("app_admin"));
    }
}
