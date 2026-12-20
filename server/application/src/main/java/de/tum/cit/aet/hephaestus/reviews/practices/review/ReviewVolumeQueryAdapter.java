package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.PracticeReviewVolumeQuery;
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
        return Math.toIntExact(reviews.countByWorkspaceIdAndCreatedAtGreaterThanEqual(workspaceId, since));
    }
}
