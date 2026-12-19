package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import java.util.UUID;

public interface ReviewService extends ReviewSnapshotQuery {
    UUID request(ReviewRequest request);

    boolean start(long workspaceId, UUID reviewId);

    void complete(long workspaceId, UUID reviewId, ReviewCompletion completion);

    boolean cancel(long workspaceId, UUID reviewId);
}
