package de.tum.cit.aet.hephaestus.mentoring.feedback.adapter;

import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackHistoryEntry;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.ReadableFeedback;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** {@link ReadableFeedback} from the feedback history that its developer sees. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReadableFeedbackAdapter implements ReadableFeedback {
    private static final Set<FeedbackDestination> PLACES =
            Set.of(FeedbackDestination.PRACTICE_PAGE, FeedbackDestination.ON_WORK);

    private final FeedbackHistoryQuery history;

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> readable(long workspaceId, long accountId, Collection<UUID> feedbackIds) {
        return feedbackIds.stream()
                .map(id -> history.find(workspaceId, id, accountId))
                .flatMap(Optional::stream)
                .filter(row -> row.wordsAllowed()
                        && row.deliveredAt() != null
                        && row.body() != null
                        && row.copiesRecorded()
                        && row.copyAuthorityComplete()
                        && PLACES.contains(row.destination()))
                .map(FeedbackHistoryEntry::feedbackId)
                .collect(Collectors.toUnmodifiableSet());
    }
}
