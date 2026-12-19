package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import java.time.Instant;

public interface PracticeReviewVolumeQuery {
    int countSince(long workspaceId, Instant since);
}
