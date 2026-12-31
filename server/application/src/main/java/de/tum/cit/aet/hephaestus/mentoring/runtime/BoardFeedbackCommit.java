package de.tum.cit.aet.hephaestus.mentoring.runtime;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.reviews.spi.StoppedPractices;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Whether every practice of the review may still speak on the board. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class BoardFeedbackCommit {
    private final FeedbackModeQuery feedbackModes;
    private final StoppedPractices stoppedPractices;

    boolean allows(long workspace, UUID reviewId, Set<Long> practices) {
        // A resume opens the places again, but not for a review that was asked for before the stop.
        if (stoppedPractices.ofReview(workspace, reviewId).stream().anyMatch(practices::contains)) return false;
        var places = feedbackModes.effectivePlaces(workspace, List.copyOf(practices));
        return practices.stream()
                .allMatch(practice -> places.getOrDefault(practice, FeedbackPlaces.of(FeedbackMode.OFF))
                        .allowsUnasked(FeedbackDestination.ON_WORK));
    }
}
