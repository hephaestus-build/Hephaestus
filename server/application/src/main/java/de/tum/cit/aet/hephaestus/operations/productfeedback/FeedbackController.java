package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.sessions.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FeedbackDTOs.FeedbackRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

@WorkspaceScopedController
@TeamOnly
@ConditionalOnServerRole
@RequestMapping("/product-feedback")
@PreAuthorize("@workspaceSecure.isMember()")
@RequiredArgsConstructor
public class FeedbackController {
    private final FeedbackService feedback;

    @RateLimited(RateLimit.START_WORK)
    @PostMapping
    @Operation(
            operationId = "submitWorkspaceProductFeedback",
            summary = "Send product feedback to instance administrators")
    public FilingDTOs.FeedbackReceiptDTO feedback(
            WorkspaceContext workspace, @Valid @RequestBody FeedbackRequestDTO request) {
        return feedback.add(
                request,
                CurrentAccount.requireId(),
                workspace.id(),
                CurrentAccount.roles().contains("app_admin"));
    }
}
