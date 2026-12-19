package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import java.util.List;
import java.util.UUID;

/** {@link ResultHistoryQuery#reviewsReadAsContext} for a caller that already loaded the results. */
public interface ReviewContextResults {
    /** Those of the results that the review {@code readerId} may read as context, in their order. */
    List<Result> readAsContext(long workspaceId, UUID readerId, List<Result> results);
}
