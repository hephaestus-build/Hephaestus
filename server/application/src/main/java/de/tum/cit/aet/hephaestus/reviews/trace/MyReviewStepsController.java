package de.tum.cit.aet.hephaestus.reviews.trace;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallsDTO;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequiredArgsConstructor
public class MyReviewStepsController {
    private final ReviewStepsService steps;

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/my-reviews/{reviewId}/calls")
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(
            operationId = "listMyReviewCalls",
            summary = "List the calls of a review",
            description = "Lists calls with their state and the workflow phases the reader may see.")
    public ReviewCallsDTO list(WorkspaceContext workspace, @PathVariable UUID reviewId, @RequestParam long itemId) {
        return steps.ofOwnReview(workspace.id(), itemId, reviewId);
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/my-reviews/{reviewId}/calls/{callId}")
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(operationId = "getMyReviewCall", summary = "Open a call that wrote your feedback")
    public ReviewCallDetailDTO detail(
            WorkspaceContext workspace,
            @PathVariable UUID reviewId,
            @PathVariable UUID callId,
            @RequestParam long itemId) {
        return steps.oneOwn(workspace.id(), itemId, reviewId, callId);
    }
}
