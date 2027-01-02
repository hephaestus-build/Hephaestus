package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.spi.PracticeReviewVolumeQuery;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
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
        return Math.toIntExact(
                reviews.countByWorkspaceIdAndKindNotAndCreatedAtGreaterThanEqual(workspaceId, ReviewKind.TRIAL, since));
    }
}
