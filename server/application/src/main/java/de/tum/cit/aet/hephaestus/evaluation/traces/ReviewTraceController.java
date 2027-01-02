package de.tum.cit.aet.hephaestus.evaluation.traces;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.evaluation.traces.dto.ReviewCallDetailDTO;
import de.tum.cit.aet.hephaestus.evaluation.traces.dto.ReviewCallsDTO;
import de.tum.cit.aet.hephaestus.evaluation.traces.dto.ReviewTraceDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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
@RequestMapping("/evaluation/traces/reviews")
@RequireWorkspaceAdminMembership
@Tag(name = "Evaluation traces")
@RequiredArgsConstructor
public class ReviewTraceController {
    private final ReviewTraces traces;
    private final TraceCalls steps;

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/{reviewId}")
    @Operation(
            operationId = "getReviewEvaluationTrace",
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
            operationId = "listEvaluationTraceCalls",
            summary = "List the calls of a review",
            description = "Lists calls with their state and the workflow phases the reader may see.")
    public ReviewCallsDTO listCalls(WorkspaceContext workspace, @PathVariable UUID reviewId) {
        return steps.ofReview(
                workspace.id(), reviewId, SecurityUtils.getCurrentAccountId().orElseThrow());
    }

    @GetMapping("/{reviewId}/calls/{callId}")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @Operation(
            operationId = "getEvaluationTraceCall",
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
