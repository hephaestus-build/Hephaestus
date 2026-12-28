package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface ReviewQueries {
    /**
     * @param trialRequesterId the only requester whose trials to list, or null to exclude trials
     */
    Page<Review> search(long workspaceId, ReviewFilterParams filter, @Nullable Long trialRequesterId, Pageable page);

    long countMatching(long workspaceId, ReviewFilterParams filter, @Nullable Long trialRequesterId);
}
