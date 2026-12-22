package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeReviewVolumeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewVolumeQueryAdapter implements PracticeReviewVolumeQuery {
    private final ReviewRepository reviews;

    @Override
    public int countSince(long workspaceId, Instant since) {
        return Math.toIntExact(reviews.countByWorkspaceIdAndOriginNotAndCreatedAtGreaterThanEqual(
                workspaceId, ReviewOrigin.TRIAL, since));
    }
}
