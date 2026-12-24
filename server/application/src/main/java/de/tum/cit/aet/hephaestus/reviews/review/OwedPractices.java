package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository.OwedPractice;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The practices that the reviews of an item left unmeasured and still owe. A stop of a practice ends what the reviews
 * from before it owe, so a resume replays none of it.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class OwedPractices {
    private final ReviewItemRepository memberships;
    private final ReviewPracticeQueries practices;

    /** What the item's newest reviews owe: {@link ReviewItemRepository#lastWithheld(long, long, Collection)}. */
    Set<Long> ofItem(long workspaceId, long itemId, Collection<String> reasons) {
        return sinceTheLastStop(workspaceId, memberships.lastWithheld(workspaceId, itemId, reasons));
    }

    /** What {@code version} owes: {@link ReviewItemRepository#owedAtVersion(long, long, String, Collection)}. */
    Set<Long> atVersion(long workspaceId, long itemId, String version, Collection<String> reasons) {
        return sinceTheLastStop(workspaceId, memberships.owedAtVersion(workspaceId, itemId, version, reasons));
    }

    private Set<Long> sinceTheLastStop(long workspaceId, List<OwedPractice> owed) {
        var inUse = practices.inUseById(
                workspaceId, owed.stream().map(OwedPractice::getPracticeId).collect(Collectors.toSet()));
        return owed.stream()
                .filter(row -> {
                    var practice = inUse.get(row.getPracticeId());
                    return practice != null && !practice.stoppedSince(row.getAskedAt());
                })
                .map(OwedPractice::getPracticeId)
                .collect(Collectors.toUnmodifiableSet());
    }
}
