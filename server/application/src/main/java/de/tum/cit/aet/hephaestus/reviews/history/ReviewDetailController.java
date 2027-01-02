package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewDetailQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewDetailDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

/** One review as an administrator reads it. {@link ReviewSummaryController} lists the reviews. */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practices/reviews")
@Tag(name = "Practice reviews")
@RequiredArgsConstructor
@RequireAtLeastWorkspaceAdmin
public class ReviewDetailController {
    private final ReviewDetailQueryService details;

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/{reviewId}")
    @Operation(operationId = "getReview", summary = "Get a review")
    public ReviewDetailDTO get(WorkspaceContext ws, @PathVariable UUID reviewId) {
        return details.detailForRequester(
                ws.id(), reviewId, SecurityUtils.getCurrentAccountId().orElseThrow());
    }
}
