package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.mentoring.basis.PrivateSources;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewCopies;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * The copy record of feedback: the people whose words its own composition read. A person's erasure reads it to find the
 * feedback that can hold their words, and each record's own rows decide. A record is complete when it names all of them.
 * A record that is not complete names everyone whose words the feedback may contain: the people of the results of its own
 * review and of the results that it cites. When the records of those results are not complete, it also names everyone whom
 * a result of the workspace copied.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FeedbackCopiedIdentities {
    private final FeedbackRepository feedback;
    private final FeedbackCopiedIdentityRepository copies;
    private final ReviewCopies reviews;
    private final ResultHistoryQuery results;

    /**
     * Each admitted result's copy record names everyone in the work captured up to the seal. For each read after
     * the seal, the call must name the result or feedback ID. A previous text contributes both the custody of its
     * citations and its own copy record, including what it took from still earlier texts.
     *
     * <p>The caller holds the copy fence and the results before taking any feedback lock. Check the developer
     * and the copy record of each earlier text under that lock. An incomplete record needs the people of the results.
     */
    public CopiedPeople privateCall(
            long workspaceId, UUID reviewId, long developer, PrivateSources read, Set<UUID> resultIds) {
        var entries = results.findAll(workspaceId, resultIds, developer, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW);
        var people = new ArrayList<PersonCopyIdentity>();
        entries.values().forEach(entry -> people.addAll(entry.copiedIdentities()));
        boolean complete = read.complete() && entries.keySet().containsAll(resultIds);
        var ids = read.feedback();
        if (!ids.isEmpty()) {
            var texts = feedback.lockAllByIdInAndWorkspaceId(ids, workspaceId);
            if (texts.size() != ids.size() || texts.stream().anyMatch(row -> row.getDeveloperId() != developer))
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "An earlier feedback text is no longer available.");
            complete &= texts.stream().allMatch(Feedback::isCopiedIdentitiesRecorded);
            readCopies(workspaceId, ids).values().forEach(people::addAll);
        }
        if (!complete) people.addAll(of(workspaceId, reviewId, null, resultIds).people());
        return new CopiedPeople(complete, people);
    }

    /** @param complete whether these are all the people whose words the composition read */
    public record CopiedPeople(boolean complete, List<PersonCopyIdentity> people) {
        public CopiedPeople {
            // Feedback records no maker of a change: its results do.
            people = people.stream()
                    .map(FeedbackCopiedIdentities::ofFeedback)
                    .distinct()
                    .toList();
        }
    }

    /**
     * The people to record for a new piece. When its composition does not know them all, they are the people whom the
     * review items of its own review and of the results that it cites name now. When one of those records is not complete
     * or is gone, they are also everyone whom a stored result of the workspace copied. The feedback names them for as
     * long as it is stored.
     */
    public CopiedPeople of(
            long workspaceId,
            UUID reviewId,
            @Nullable List<PersonCopyIdentity> copiedPeople,
            Collection<UUID> resultIds) {
        if (copiedPeople != null) return new CopiedPeople(true, copiedPeople);
        var copied = reviews.of(workspaceId, reviewId, resultIds);
        if (copied.complete()) return new CopiedPeople(false, copied.people());
        // Nothing tells whether a person of the workspace is only named in this piece.
        return new CopiedPeople(
                false,
                Stream.concat(copied.people().stream(), reviews.ofWorkspace(workspaceId).stream())
                        .map(PersonCopyIdentity::withWords)
                        .toList());
    }

    private static PersonCopyIdentity ofFeedback(PersonCopyIdentity person) {
        return person.withMadeChange(null);
    }

    /**
     * Records the people of one feedback, in the transaction that stores it. A complete record without people says that
     * the composition read nobody's words.
     *
     * @param copied the people whose words this feedback's composition read, not those of the review's other feedback
     * @throws IllegalStateException when this feedback already has a complete record: what a composition read does not
     *     change
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(Feedback row, CopiedPeople copied) {
        if (row.isCopiedIdentitiesRecorded())
            throw new IllegalStateException("This feedback already has its copy record.");
        if (copied.complete()) {
            row.setCopiedIdentitiesRecorded(true);
            feedback.saveAndFlush(row);
        }
        copies.saveAllAndFlush(copied.people().stream()
                .distinct()
                .map(person -> FeedbackCopiedIdentity.of(row, person))
                .toList());
    }

    /** The recorded people of each of these pieces that names any. */
    @Transactional(readOnly = true)
    public Map<UUID, List<PersonCopyIdentity>> recorded(long workspaceId, Collection<UUID> feedbackIds) {
        return readCopies(workspaceId, feedbackIds);
    }

    private Map<UUID, List<PersonCopyIdentity>> readCopies(long workspaceId, Collection<UUID> feedbackIds) {
        if (feedbackIds.isEmpty()) return Map.of();
        return copies.findByWorkspaceIdAndFeedbackIdInOrderById(workspaceId, feedbackIds).stream()
                .collect(Collectors.groupingBy(
                        FeedbackCopiedIdentity::getFeedbackId,
                        Collectors.mapping(FeedbackCopiedIdentity::identity, Collectors.toList())));
    }
}
