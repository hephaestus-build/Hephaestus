package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.mentor.basis.PrivateSources;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.CopyAssignment;
import de.tum.cit.aet.hephaestus.reviews.review.CopyAssignments;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
 * A record that is not complete names everyone whose words the feedback may contain: each read of a composition goes
 * into the receipt of its job before the feedback is prepared, and the record takes the people of those receipts. When
 * the receipts of its own review cannot vouch for it, the record also takes everyone whom a result of the workspace
 * copied.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FeedbackCopiedIdentities {
    private final FeedbackRepository feedback;
    private final FeedbackCopiedIdentityRepository copies;
    private final CopyAssignments assignments;
    private final HistoryCustodyQuery custody;
    private final ResultHistoryQuery results;

    /**
     * Each admitted result's copy record names everyone in the work captured up to the seal. For each read after
     * the seal, the call must name the result or feedback ID. A previous text contributes both the custody of its
     * citations and its own copy record, including what it took from still earlier texts.
     *
     * <p>Read these after the result hold and before taking a recipient lock, as for {@link #of}. Read any needed
     * receipts before locking earlier feedback. An erasure can hold the copy fence while it waits for that feedback.
     */
    public CopiedPeople privateCall(
            long workspaceId, UUID reviewId, long developer, PrivateSources read, Set<UUID> resultIds) {
        var entries = results.findAll(workspaceId, resultIds, developer, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW);
        var people = new ArrayList<PersonCopyIdentity>();
        entries.values().forEach(entry -> people.addAll(entry.copiedIdentities()));
        boolean complete = read.complete() && entries.keySet().containsAll(resultIds);
        var ids = read.feedback();
        // An incomplete record can become complete, but a complete record stays complete.
        if (complete && !ids.isEmpty()) {
            var texts = feedback.findByWorkspaceIdAndIdIn(workspaceId, ids);
            complete = texts.size() == ids.size() && texts.stream().allMatch(Feedback::isCopiedIdentitiesRecorded);
        }
        if (!complete) people.addAll(of(workspaceId, reviewId, null, resultIds).people());
        if (!ids.isEmpty()) {
            var texts = feedback.lockAllByIdInAndWorkspaceId(ids, workspaceId);
            if (texts.size() != ids.size() || texts.stream().anyMatch(row -> row.getDeveloperId() != developer))
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "An earlier feedback text is no longer available.");
            readCopies(workspaceId, ids).values().forEach(people::addAll);
        }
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
     * receipts of the jobs behind it name now: those of its own review, whose composition wrote it, and of the results that
     * it cites. When the receipts of its own review cannot vouch for it, because a result of that review has no job or a
     * receipt is gone or not complete, they are also everyone whom a stored result of the workspace copied. The feedback
     * names them for as long as it is stored.
     *
     * <p>Call this before the transaction holds a person's identity: the read waits for an erasure that owns the copies,
     * and that erasure may wait for the identity.
     */
    public CopiedPeople of(
            long workspaceId,
            UUID reviewId,
            @Nullable List<PersonCopyIdentity> copiedPeople,
            Collection<UUID> resultIds) {
        if (copiedPeople != null) return new CopiedPeople(true, copiedPeople);
        var own = assignments.own(workspaceId, reviewId);
        var cited = assignments.cited(workspaceId, resultIds);
        var ownJobs = jobs(own);
        var found = custody.findEach(
                workspaceId,
                Stream.concat(ownJobs.stream(), jobs(cited).stream()).distinct().toList());
        var people = found.values().stream()
                .flatMap(each -> each.copiedIdentities().stream())
                .distinct();
        // Each read of the composition goes into the receipt of a job of its own review, so only those receipts can
        // vouch. A cited result's own complete record covers its words. Retention deletes a job and its receipt long
        // before the results that it wrote.
        boolean vouched = !ownJobs.isEmpty()
                && ownJobs.stream().allMatch(job -> {
                    var each = found.get(job);
                    return each != null && each.complete();
                })
                && own.stream().noneMatch(item -> item.resultId() != null && item.jobId() == null);
        if (vouched) return new CopiedPeople(false, people.toList());
        return new CopiedPeople(
                false,
                Stream.concat(people, assignments.peopleOfResults(workspaceId).stream())
                        .map(PersonCopyIdentity::withWords)
                        .distinct()
                        .toList());
    }

    private static PersonCopyIdentity ofFeedback(PersonCopyIdentity person) {
        return person.withMadeChange(null);
    }

    private static List<UUID> jobs(List<CopyAssignment> items) {
        return items.stream()
                .map(CopyAssignment::jobId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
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

    /**
     * Adds to an edit's record the people of the piece that it corrects, and the people whom its own composition read. The
     * edit can keep words of both, and the receipts of the review's jobs can be gone by the time of the edit. The record
     * stays complete only when {@link #record} made it so.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void carry(Feedback edit, UUID correctedId, @Nullable List<PersonCopyIdentity> read) {
        var rows = copies.findByWorkspaceIdAndFeedbackIdInOrderById(
                edit.getWorkspaceId(), List.of(edit.getId(), correctedId));
        var present = rows.stream()
                .filter(row -> row.getFeedbackId().equals(edit.getId()))
                .map(FeedbackCopiedIdentity::identity)
                .collect(Collectors.toSet());
        var corrected = rows.stream()
                .filter(row -> row.getFeedbackId().equals(correctedId))
                .map(FeedbackCopiedIdentity::identity);
        copies.saveAllAndFlush(Stream.concat(
                        corrected,
                        read == null ? Stream.empty() : read.stream().map(FeedbackCopiedIdentities::ofFeedback))
                .distinct()
                .filter(person -> !present.contains(person))
                .map(person -> FeedbackCopiedIdentity.of(edit, person))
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
