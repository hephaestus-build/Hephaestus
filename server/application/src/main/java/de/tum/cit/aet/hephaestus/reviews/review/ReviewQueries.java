package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface ReviewQueries {
    /**
     * @param trialRequesterId the only requester whose trials to list
     */
    Page<Review> search(long workspaceId, ReviewFilterParams filter, long trialRequesterId, Pageable page);

    long countMatching(long workspaceId, ReviewFilterParams filter, long trialRequesterId);
}
