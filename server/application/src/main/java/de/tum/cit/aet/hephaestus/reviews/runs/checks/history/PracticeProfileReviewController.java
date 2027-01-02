package de.tum.cit.aet.hephaestus.reviews.runs.checks.history;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.history.OwnReviewListParams;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.history.dto.ProfileReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.history.dto.ProfileReviewDetailDTO;
import io.swagger.v3.oas.annotations.Operation;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practice-profile/reviews")
@PreAuthorize("@workspaceSecure.isMember()")
@RequiredArgsConstructor
public class PracticeProfileReviewController {
    private final PracticeProfileReviewService reviews;

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping
    @Operation(operationId = "listOwnReviews", summary = "List reviews with checks about you")
    public OffsetPageDTO<ProfileReviewDTO> list(WorkspaceContext ws, @ParameterObject OwnReviewListParams query) {
        return OffsetPageDTO.from(reviews.list(ws, query.filter(), query.pageable()));
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/{reviewId}")
    @Operation(operationId = "getOwnReview", summary = "Get your checks from a review")
    public ProfileReviewDetailDTO get(WorkspaceContext ws, @PathVariable UUID reviewId) {
        return reviews.get(ws, reviewId);
    }
}
