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
            description = "Shows the questions, answer counts, reasons for omissions and feedback on the work."
                    + " If the content is hidden, the trace gives the review ID, audience, status and day."
                    + " Reactions to feedback stay private.")
    public ReviewTraceDTO trace(WorkspaceContext workspace, @PathVariable UUID reviewId) {
        return traces.forStaff(
                workspace.id(), reviewId, SecurityUtils.getCurrentAccountId().orElseThrow());
    }

    @GetMapping("/{reviewId}/calls")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @Operation(
            operationId = "listEvaluationTraceCalls",
            summary = "List the calls of a review",
            description = "Lists the calls the reader can see, with their status, model and token counts.")
    public ReviewCallsDTO listCalls(WorkspaceContext workspace, @PathVariable UUID reviewId) {
        return steps.ofReview(
                workspace.id(), reviewId, SecurityUtils.getCurrentAccountId().orElseThrow());
    }

    @GetMapping("/{reviewId}/calls/{callId}")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @Operation(
            operationId = "getEvaluationTraceCall",
            summary = "Open a review call",
            description = "Shows the call and, if its content is available, a reference to the run and its details.")
    public ReviewCallDetailDTO getCall(
            WorkspaceContext workspace, @PathVariable UUID reviewId, @PathVariable UUID callId) {
        return steps.one(
                workspace.id(),
                reviewId,
                callId,
                SecurityUtils.getCurrentAccountId().orElseThrow());
    }
}
