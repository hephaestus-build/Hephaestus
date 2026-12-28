package de.tum.cit.aet.hephaestus.reviews.trace;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewStepDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewStepsDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewTraceDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practices/reviews")
@RequireWorkspaceAdminMembership
@Tag(name = "Practice review trace")
@RequiredArgsConstructor
public class ReviewTraceController {
    private final ReviewTraceService traces;
    private final ReviewStepsService steps;

    @GetMapping("/{reviewId}/trace")
    @Operation(
            operationId = "getReviewTrace",
            summary = "Follow a review from its event to the comments on the work",
            description = "Each planned practice with its result or the reason why it has none, and the feedback that"
                    + " rests on the results. A personal review and a review whose work may not be read any more have"
                    + " a state and a day, and no content. How a person reacted to feedback is private and is never"
                    + " part of the answer.")
    public ReviewTraceDTO trace(WorkspaceContext workspace, @PathVariable UUID reviewId) {
        return traces.forStaff(
                workspace.id(), reviewId, SecurityUtils.getCurrentAccountId().orElseThrow());
    }

    @GetMapping("/{reviewId}/steps")
    @Operation(
            operationId = "listReviewSteps",
            summary = "List the steps of a review's program",
            description = "Each step with its state and reason, and no contents. A step is what the program"
                    + " says about itself. It does not prove that a source was read. The steps of a personal review stay"
                    + " private: the list is empty and its content state is HIDDEN.")
    public ReviewStepsDTO listSteps(WorkspaceContext workspace, @PathVariable UUID reviewId) {
        return steps.ofReview(
                workspace.id(), reviewId, SecurityUtils.getCurrentAccountId().orElseThrow());
    }

    @GetMapping("/{reviewId}/steps/{stepId}")
    @Operation(
            operationId = "getReviewStep",
            summary = "Get one step with its contents",
            description =
                    "The contents can quote the reviewed work. They are absent after they were deleted, and while the work may"
                            + " not be read. A personal review has no step to get: the answer is 404.")
    public ReviewStepDetailDTO getStep(
            WorkspaceContext workspace, @PathVariable UUID reviewId, @PathVariable UUID stepId) {
        return steps.one(
                workspace.id(),
                reviewId,
                stepId,
                SecurityUtils.getCurrentAccountId().orElseThrow());
    }
}
