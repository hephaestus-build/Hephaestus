package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface ReviewQueries {
    Page<Review> search(long workspaceId, ReviewFilterParams filter, Pageable page);

    List<ReviewSignals.Attempt> attempts(
            long workspaceId,
            ReviewFilterParams filter,
            ReviewSignals.Signal signal,
            @Nullable Long version,
            Pageable page);

    long countMatching(long workspaceId, ReviewFilterParams filter);
}
