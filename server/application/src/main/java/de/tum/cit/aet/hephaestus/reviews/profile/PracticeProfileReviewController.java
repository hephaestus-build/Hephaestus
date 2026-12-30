package de.tum.cit.aet.hephaestus.reviews.profile;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.reviews.profile.dto.ProfileReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.profile.dto.ProfileReviewDetailDTO;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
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

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping
    @Operation(operationId = "listOwnReviews", summary = "List reviews with results about you")
    public OffsetPageDTO<ProfileReviewDTO> list(WorkspaceContext ws, @ParameterObject OwnReviewListParams query) {
        return OffsetPageDTO.from(reviews.list(ws, query.filter(), query.pageable()));
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/{reviewId}")
    @Operation(operationId = "getOwnReview", summary = "Get your results from a review")
    public ProfileReviewDetailDTO get(WorkspaceContext ws, @PathVariable UUID reviewId) {
        return reviews.get(ws, reviewId);
    }
}
