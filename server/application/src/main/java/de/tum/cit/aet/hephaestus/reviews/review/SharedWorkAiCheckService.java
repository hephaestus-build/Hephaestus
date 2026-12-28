package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardReviewUse;
import de.tum.cit.aet.hephaestus.reviews.spi.SharedWorkAiCheck;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.workspaces.spi.SharedWorkAiPermission;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class SharedWorkAiCheckService implements SharedWorkAiCheck, BoardReviewUse {
    private final ReviewRepository reviews;
    private final SharedWorkAiPermission permission;
    private final Members members;

    // The proxy asks before every model call, so this reads the review's own row and nothing else.
    @Override
    @Transactional(readOnly = true)
    public boolean permits(long workspaceId, UUID reviewId) {
        return reviews.findAudienceRow(workspaceId, reviewId)
                .filter(review ->
                        review.audience() != ReviewAudience.BOARD || permission.permitsSharedWork(workspaceId))
                .isPresent();
    }

    @Override
    @Transactional(readOnly = true)
    public BoardUse boardUse(long workspaceId, UUID reviewId, boolean held) {
        var review = reviews.boardRequester(workspaceId, reviewId).orElse(null);
        if (review == null) return Refused.AUTHORIZATION_CHANGED;
        var requester = review.getRequestedById();
        if (requester == null) return Refused.AUTHORIZATION_CHANGED;
        var work = new Members.Work(
                workspaceId, new Members.Board(requester), ServingUse.STARTED_REVIEW, review.getCreatedAt());
        return switch (held ? members.mayServeHeld(work) : members.mayServe(work)) {
            case ServingAnswer.Go(var models) -> new Allowed(models);
            case ServingAnswer.Wait ignored -> Refused.WAIT;
            case ServingAnswer.Ended(var reason) ->
                switch (reason) {
                    case NO_AI, CHOOSE_FIRST -> Refused.CONSENT_CHANGED;
                    case BOARD_REVIEWS_OFF -> Refused.BOARD_REVIEWS_OFF;
                    default -> Refused.AUTHORIZATION_CHANGED;
                };
        };
    }
}
