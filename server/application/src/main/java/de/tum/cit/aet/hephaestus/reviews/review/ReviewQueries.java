package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface ReviewQueries {
    /**
     * @param setupId the review setup whose reviews to list, or null for reviews of any setup or of none
     * @param trialRequesterId the only requester whose trials to list
     * @param content the teams whose results a filter by practice or group may match (ADR 0167 decision 3),
     *     and the reviews whose submitted version ended, which the filter excludes
     */
    Page<Review> search(
            long workspaceId,
            ReviewFilterParams filter,
            @Nullable UUID setupId,
            @Nullable Long trialRequesterId,
            TeamContent content,
            Pageable page);

    long countMatching(
            long workspaceId, ReviewFilterParams filter, @Nullable Long trialRequesterId, TeamContent content);
}
