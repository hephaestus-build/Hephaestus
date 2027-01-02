package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.MyReviewsQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.MyReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.OwnItemTraceQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.dto.FollowedItemTraceDTO;
import io.swagger.v3.oas.annotations.Operation;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequiredArgsConstructor
public class MyReviewsController {
    private final MyReviewsQueryService reviews;
    private final OwnItemTraceQueryService traces;

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/my-reviews/{reviewId}")
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(operationId = "getMyReview", summary = "Read a review of your work and its runs")
    public FollowedItemTraceDTO detail(WorkspaceContext workspace, @PathVariable UUID reviewId) {
        return traces.followed(workspace.id(), reviewId);
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/my-reviews")
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(operationId = "listMyReviews", summary = "List reviews of your work, including reviews in progress")
    public CursorPageDTO<MyReviewDTO> list(
            WorkspaceContext workspace,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") int size) {
        return reviews.list(workspace.id(), cursor, size);
    }
}
