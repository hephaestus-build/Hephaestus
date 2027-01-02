package de.tum.cit.aet.hephaestus.evaluation.traces;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.evaluation.traces.dto.FollowedItemTraceDTO;
import de.tum.cit.aet.hephaestus.evaluation.traces.dto.ItemTraceDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.history.OwnItemReviews;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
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
    private final ItemTraces query;
    private final OwnItemReviews own;

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/items/{itemId}")
    @RequireWorkspaceAdminMembership
    @Operation(operationId = "getItemEvaluationTrace", summary = "Trace reviews of an item")
    public ItemTraceDTO trace(WorkspaceContext ws, @PathVariable long itemId) {
        return query.trace(ws.id(), itemId, SecurityUtils.getCurrentAccountId().orElseThrow());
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
                progress.open() || item.review().status().isTerminal()
                        ? progress.state().live()
                        : null,
                progress.execution().runs(),
                progress.execution().outcomes());
    }
}
