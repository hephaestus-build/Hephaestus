package de.tum.cit.aet.hephaestus.reviews.requests.spi;

import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewSnapshotQuery;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ReviewService extends ReviewSnapshotQuery {
    /** A live test estimate in USD. Empty if there is no comparable measurement. */
    Optional<BigDecimal> estimateTest(ReviewRequest request);

    /** Both tests run on the same captured version. Neither starts if the other is refused. */
    List<UUID> compareTests(ReviewRequest first, ReviewRequest second);

    UUID request(ReviewRequest request);

    boolean start(long workspaceId, UUID reviewId);

    void complete(long workspaceId, UUID reviewId, ReviewCompletion completion);

    boolean cancel(long workspaceId, UUID reviewId);
}
