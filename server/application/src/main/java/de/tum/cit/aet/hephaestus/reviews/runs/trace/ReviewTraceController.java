package de.tum.cit.aet.hephaestus.reviews.runs.trace;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.dto.ReviewCallDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.dto.ReviewCallsDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.dto.ReviewTraceDTO;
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

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/{reviewId}/trace")
    @Operation(
            operationId = "getReviewTrace",
            summary = "Follow a review from its event to the comments on the work",
            description = "Each planned practice with its check or the reason why it has none, and the feedback that"
                    + " rests on the checks. A personal review and a review whose work may not be read any more have"
                    + " a state and a day, and no content. How a person reacted to feedback is private and is never"
                    + " part of the answer.")
    public ReviewTraceDTO trace(WorkspaceContext workspace, @PathVariable UUID reviewId) {
        return traces.forStaff(
                workspace.id(), reviewId, SecurityUtils.getCurrentAccountId().orElseThrow());
    }

    @GetMapping("/{reviewId}/calls")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @Operation(
            operationId = "listReviewCalls",
            summary = "List the calls of a review",
            description = "Lists calls with their state and the workflow phases the reader may see.")
    public ReviewCallsDTO listCalls(WorkspaceContext workspace, @PathVariable UUID reviewId) {
        return steps.ofReview(
                workspace.id(), reviewId, SecurityUtils.getCurrentAccountId().orElseThrow());
    }

    @GetMapping("/{reviewId}/calls/{callId}")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @Operation(
            operationId = "getReviewCall",
            summary = "Open a review call",
            description = "Shows the answer, refusals, failure and log when the reader can open the captured work.")
    public ReviewCallDetailDTO getCall(
            WorkspaceContext workspace, @PathVariable UUID reviewId, @PathVariable UUID callId) {
        return steps.one(
                workspace.id(),
                reviewId,
                callId,
                SecurityUtils.getCurrentAccountId().orElseThrow());
    }
}
