package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewContentAvailability;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** The review routes' rule on an ended submitted version, for the readers of other modules. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewContentAvailabilityService implements ReviewContentAvailability {

    private final ReviewRepository reviews;
    private final ReviewContentStates states;

    @Override
    public boolean available(long workspaceId, UUID reviewId) {
        return reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .map(review -> !states.unavailable(workspaceId, List.of(review)).contains(reviewId))
                .orElse(false);
    }
}
