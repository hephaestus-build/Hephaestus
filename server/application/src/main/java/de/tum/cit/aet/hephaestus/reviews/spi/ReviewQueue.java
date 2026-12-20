package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.List;
import java.util.UUID;

public interface ReviewQueue {
    UUID enqueue(ReviewSnapshot review, long itemId, List<ReviewAssignmentId> assignments);
}
