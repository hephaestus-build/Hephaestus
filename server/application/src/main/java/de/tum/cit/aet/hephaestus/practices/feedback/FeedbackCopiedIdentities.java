package de.tum.cit.aet.hephaestus.practices.feedback;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The copy record of feedback: every person whose words its own composition read. A person's erasure reads it to find
 * the feedback that can hold their words. Feedback without a record goes with the job that made its results instead, so
 * a caller that does not know every person records nothing.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FeedbackCopiedIdentities {
    private final FeedbackRepository feedback;
    private final FeedbackCopiedIdentityRepository copies;

    /**
     * Records the people of one feedback, in the transaction that stores it. An empty collection says that the
     * composition read nobody's words.
     *
     * @param people every person whose words this feedback's composition read, not those of the review's other feedback
     * @throws IllegalStateException when this feedback already has a record: what a composition read does not change
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(Feedback row, Collection<PersonCopyIdentity> people) {
        if (row.isCopiedIdentitiesRecorded())
            throw new IllegalStateException("This feedback already has its copy record.");
        row.setCopiedIdentitiesRecorded(true);
        feedback.saveAndFlush(row);
        copies.saveAllAndFlush(people.stream()
                .distinct()
                .map(person -> FeedbackCopiedIdentity.of(row, person))
                .toList());
    }

    /** The recorded people of each of these pieces that names any. */
    @Transactional(readOnly = true)
    public Map<UUID, List<PersonCopyIdentity>> recorded(long workspaceId, Collection<UUID> feedbackIds) {
        if (feedbackIds.isEmpty()) return Map.of();
        return copies.findByWorkspaceIdAndFeedbackIdInOrderById(workspaceId, feedbackIds).stream()
                .collect(Collectors.groupingBy(
                        FeedbackCopiedIdentity::getFeedbackId,
                        Collectors.mapping(FeedbackCopiedIdentity::identity, Collectors.toList())));
    }
}
