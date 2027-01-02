package de.tum.cit.aet.hephaestus.evaluation.traces;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.evaluation.traces.dto.FollowedItemTraceDTO;
import de.tum.cit.aet.hephaestus.evaluation.traces.dto.ItemTraceDTO;
import de.tum.cit.aet.hephaestus.evaluation.traces.dto.ReviewLineageDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.findings.reviewoutput.ReviewLineageFilterParams;
import de.tum.cit.aet.hephaestus.reviews.runs.OwnItemReviews;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/evaluation/traces")
@Tag(name = "Evaluation traces")
@RequiredArgsConstructor
@Validated
public class ItemTraceController {
    private final TraceLineage lineage;
    private final ItemTraces query;
    private final OwnItemReviews own;

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/items/{itemId}")
    @RequireWorkspaceAdminMembership
    @Operation(operationId = "getItemEvaluationTrace", summary = "Trace reviews of an item")
    public ItemTraceDTO trace(WorkspaceContext ws, @PathVariable long itemId) {
        return query.trace(ws.id(), itemId);
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/items/{itemId}/mine")
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(operationId = "getOwnItemEvaluationTrace", summary = "Trace your checks from an item review")
    public FollowedItemTraceDTO own(WorkspaceContext ws, @PathVariable long itemId, @RequestParam UUID reviewId) {
        return followed(own.followed(ws.id(), itemId, reviewId));
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/mine/{reviewId}")
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(operationId = "getMyEvaluationTrace", summary = "Read a review of your work and its runs")
    public FollowedItemTraceDTO detail(WorkspaceContext workspace, @PathVariable UUID reviewId) {
        return followed(own.followed(workspace.id(), reviewId));
    }

    private static FollowedItemTraceDTO followed(OwnItemReviews.Progress progress) {
        var item = progress.item();
        return new FollowedItemTraceDTO(
                item.item(),
                item.review(),
                item.events(),
                item.checks(),
                progress.state().live(),
                progress.execution().runs(),
                progress.execution().outcomes());
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/lineage")
    @RequireWorkspaceAdminMembership
    @ApiResponse(responseCode = "200", description = "The lineage")
    @ApiResponse(
            responseCode = "410",
            description = "Evidence no longer available",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @Operation(operationId = "getEvaluationTraceLineage", summary = "Trace an item, review, check, problem or feedback")
    public ReviewLineageDTO lineage(WorkspaceContext ws, @Valid @ParameterObject ReviewLineageFilterParams filter) {
        return lineage.graph(
                ws.id(), filter, SecurityUtils.getCurrentAccountId().orElseThrow());
    }
}
