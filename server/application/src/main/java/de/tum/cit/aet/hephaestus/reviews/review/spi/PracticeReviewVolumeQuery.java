package de.tum.cit.aet.hephaestus.reviews.review.spi;

import java.time.Instant;

public interface PracticeReviewVolumeQuery {
    int countSince(long workspaceId, Instant since);
}
