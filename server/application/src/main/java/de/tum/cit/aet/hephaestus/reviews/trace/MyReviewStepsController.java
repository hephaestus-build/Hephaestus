package de.tum.cit.aet.hephaestus.reviews.trace;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewStepsDTO;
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

    @GetMapping("/my-reviews/{reviewId}/steps")
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(
            operationId = "listMyReviewSteps",
            summary = "List the steps of a review of your work",
            description = "Each try of each step with its state and reason, and no contents. The list has the steps of"
                    + " the practices that your page of this review shows. A step is what the program says about"
                    + " itself. It does not prove that a source was read.")
    public ReviewStepsDTO list(WorkspaceContext workspace, @PathVariable UUID reviewId, @RequestParam long itemId) {
        return steps.ofOwnReview(workspace.id(), itemId, reviewId);
    }
}
