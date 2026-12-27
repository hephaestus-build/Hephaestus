package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.delivery.action.CommentPlacements;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.delivery.contract.Messages;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** The Mentor owns the words and the decision to withhold them. Delivery records the provider's answer. */
@Repository
@Transactional
@RequiredArgsConstructor
public class FeedbackCopyRepository {
    private final FeedbackCopyRows rows;
    private final CommentPlacements placements;
    private final CommentPlacements.Writes writes;
    private final CommentPlacements.Plans plans;
    private final CommentPlacements.Corrections corrections;
    private final Messages.Threads threads;
    static final String SUPPORT_OF_COPY = FeedbackCopyRows.SUPPORT_OF_COPY;
    static final String RESTS_ON_INCORRECT_RESULT = FeedbackCopyRows.RESTS_ON_INCORRECT_RESULT;
    /**
     * Whether copy {@code c} may still be written: {@link FeedbackCopyCleanupCustody#release} in SQL. A
     * settled conversation copy is resolved, as a posted one is (#5449). So is an edit that names its comment.
     */
    static final String UNRESOLVED = " " + """
        (coalesce(cp.posted_at,c.chat_posted_at) IS NULL AND cp.edited_ref IS NULL
         AND (coalesce(cp.write_started_at,c.chat_write_started_at) IS NOT NULL OR coalesce(cp.state,c.chat_state) = 'WRITE_STARTED')
         AND NOT (coalesce(cp.state,c.chat_state) IN ('FAILED','WITHHELD') AND coalesce(cp.readback,c.chat_readback) IS NOT DISTINCT FROM 'ABSENT')
         AND NOT (c.kind = 'CHAT_TURN' AND coalesce(cp.last_error,c.chat_last_error) IS NOT NULL))
        """;
    /** A conversation copy of feedback: the turn that claimed it and the answer that a receipt bound, where known. */
    public interface ChatCopy {
        @Nullable
        UUID getTurn();

        @Nullable
        UUID getEntry();
    }

    public record CopyCount(UUID feedbackId, FeedbackCopyState state, long count, long bodyCount) {}

    public interface RemovableCopy {
        UUID getFeedbackId();

        long getItemId();
    }

    public interface UnsettledClaim {
        UUID getFeedbackId();

        UUID getCopyId();

        Instant getWriteStartedAt();

        long getPersonAccountId();
    }

    public List<CopyCount> copyCounts(
            long workspaceId, Collection<UUID> feedbackIds, Set<FeedbackStopReason> privateReasons) {
        return rows
                .counts(
                        workspaceId,
                        feedbackIds,
                        privateReasons.stream().map(Enum::name).collect(Collectors.toSet()))
                .stream()
                .map(r -> new CopyCount(
                        r.getFeedbackId(), FeedbackCopyState.valueOf(r.getState()), r.getTotal(), r.getBodies()))
                .toList();
    }

    /** The caller holds the texts. A person erasure takes the selected copies before it takes the whole text. */
    public int erase(long workspaceId, Collection<UUID> selected, boolean copiesOnly) {
        if (selected.isEmpty()) return 0;
        UUID[] ids = selected.toArray(UUID[]::new);
        var comments = rows.commentsToDelete(workspaceId, ids, copiesOnly).toArray(UUID[]::new);
        placements.erase(workspaceId, comments);
        threads.erase(workspaceId, rows.threadsToDelete(workspaceId, new UUID[0], comments));
        return copiesOnly ? rows.eraseCopies(workspaceId, ids) : rows.eraseTexts(workspaceId, ids);
    }

    /** The caller deletes the thread decisions in the same transaction. A decision that is gone has no message. */
    public void eraseThreadMessages(long workspaceId, Collection<UUID> threadIds) {
        threads.erase(workspaceId, rows.threadsToDelete(workspaceId, threadIds.toArray(UUID[]::new), new UUID[0]));
    }

    public void saveAll(List<FeedbackCopy> copies) {
        var saved = rows.saveAllAndFlush(copies);
        for (int i = 0; i < copies.size(); i++) {
            var receipt = copies.get(i).getPlacement();
            if (receipt != null) {
                placements.create(receipt);
                saved.get(i).setPlacement(receipt);
            }
        }
    }

    public FeedbackCopy saveAndFlush(FeedbackCopy copy) {
        saveAll(List.of(copy));
        return copy;
    }

    public void flush() {
        rows.flush();
    }

    private List<FeedbackCopy> withReceipts(long workspaceId, List<FeedbackCopy> copies, boolean lock) {
        UUID[] ids = copies.stream()
                .filter(c -> c.getKind() != FeedbackCopyKind.CHAT_TURN)
                .map(FeedbackCopy::getId)
                .toArray(UUID[]::new);
        var receipts = placements.read(workspaceId, ids, lock);
        for (var copy : copies) {
            if (copy.getKind() == FeedbackCopyKind.CHAT_TURN) continue;
            var receipt = receipts.get(copy.getId());
            if (receipt == null || !receipt.ownerId().equals(copy.getFeedbackId()))
                throw new IllegalStateException("A comment has no matching placement.");
            copy.setPlacement(receipt);
        }
        return copies;
    }

    public Optional<FeedbackCopy> findById(UUID id) {
        return rows.findById(id)
                .map(c -> withReceipts(c.getWorkspaceId(), List.of(c), false).getFirst());
    }

    public Optional<FeedbackCopy> findByIdAndWorkspaceId(UUID id, long workspaceId) {
        return rows.findByIdAndWorkspaceId(id, workspaceId)
                .map(c -> withReceipts(workspaceId, List.of(c), false).getFirst());
    }

    public void mark(FeedbackCopy copy, String marker) {
        placements.mark(copy.getWorkspaceId(), copy.getId(), marker);
        var r = Objects.requireNonNull(copy.getPlacement());
        copy.setPlacement(new CommentPlacements.Receipt(
                r.workspaceId(),
                r.copyId(),
                r.ownerId(),
                r.wanted(),
                r.seen(),
                r.state(),
                r.readback(),
                r.lastError(),
                r.stopReason(),
                r.writeStartedAt(),
                r.writeSentAt(),
                r.writeKey(),
                marker,
                r.externalRef(),
                r.externalUrl(),
                r.threadRef(),
                r.editedRef(),
                r.editedUrl(),
                r.observedKey(),
                r.observedMarker(),
                r.postedAt()));
    }

    public void locate(
            FeedbackCopy copy, String ref, @Nullable String url, @Nullable String thread, String marker, String key) {
        placements.locate(
                copy.getWorkspaceId(), copy.getId(), new CommentPlacements.Location(ref, url, thread), marker, key);
    }

    public int withholdIncorrect(long workspaceId, UUID feedbackId) {
        var ids = incorrectCopyIds(workspaceId, feedbackId);
        int changed = 0;
        for (var copy : lockByFeedbackId(workspaceId, feedbackId))
            if (ids.contains(copy.getId()))
                changed += withholdCopy(workspaceId, feedbackId, copy.getId(), "RESULT_MARKED_INCORRECT");
        return changed;
    }

    public int restoreUnsent(long workspaceId, UUID feedbackId) {
        var held = lockByFeedbackId(workspaceId, feedbackId);
        var marked = incorrectCopyIds(workspaceId, feedbackId);
        if (held.stream().anyMatch(c -> c.getKind() == FeedbackCopyKind.CHAT_TURN))
            return marked.isEmpty() ? rows.restoreChat(workspaceId, feedbackId) : 0;
        var ids = held.stream()
                .filter(c -> c.getState() == FeedbackCopyState.WITHHELD
                        && c.getStopReason() == FeedbackStopReason.RESULT_MARKED_INCORRECT
                        && c.getRemovalAskedAt() == null
                        && c.getWriteStartedAt() == null
                        && c.getPostedAt() == null
                        && c.getExternalRef() == null
                        && !marked.contains(c.getId()))
                .map(FeedbackCopy::getId)
                .toList();
        if (ids.isEmpty()) return 0;
        int count = plans.restoreUnsent(workspaceId, feedbackId, ids);
        rows.reason(workspaceId, ids, null);
        return count;
    }

    public int withholdPlanned(long workspaceId, UUID feedbackId, @Nullable String reason) {
        var held = lockByFeedbackId(workspaceId, feedbackId);
        if (held.stream().anyMatch(c -> c.getKind() == FeedbackCopyKind.CHAT_TURN))
            return rows.withholdChat(workspaceId, feedbackId, reason);
        var ids = held.stream()
                .filter(c -> c.getState() == FeedbackCopyState.PLANNED
                        && (c.getWriteStartedAt() == null || c.getReadback() == FeedbackCopyReadback.ABSENT))
                .map(FeedbackCopy::getId)
                .toList();
        if (ids.isEmpty()) return 0;
        rows.reason(workspaceId, ids, reason);
        return plans.withholdPlanned(workspaceId, feedbackId);
    }

    public List<FeedbackCopy> findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(long workspaceId, UUID feedbackId) {
        return withReceipts(
                workspaceId, rows.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspaceId, feedbackId), false);
    }

    public List<FeedbackCopy> findByWorkspaceIdAndFeedbackIdInOrderByPositionAsc(
            long workspaceId, Collection<UUID> feedbackIds) {
        return withReceipts(
                workspaceId, rows.findByWorkspaceIdAndFeedbackIdInOrderByPositionAsc(workspaceId, feedbackIds), false);
    }

    public List<FeedbackCopy> findByWorkspaceIdAndIdIn(long workspaceId, Collection<UUID> ids) {
        return withReceipts(workspaceId, rows.findByWorkspaceIdAndIdIn(workspaceId, ids), false);
    }

    public List<FeedbackCopy> lockByFeedbackId(long workspaceId, UUID feedbackId) {
        return withReceipts(workspaceId, rows.lockByFeedbackId(workspaceId, feedbackId), true);
    }

    public List<ChatCopy> chatCopiesOf(long workspaceId, UUID[] feedbackIds) {
        return rows.chatCopiesOf(workspaceId, feedbackIds);
    }

    public List<UUID> lockCopiesAndFindHeld(long workspaceId, UUID[] feedbackIds) {
        return rows.lockCopiesAndFindHeld(workspaceId, feedbackIds);
    }

    public List<UUID> lockThreadsAndFindHeld(long workspaceId, UUID[] feedbackIds) {
        return rows.lockThreadsAndFindHeld(workspaceId, feedbackIds);
    }

    public Set<UUID> incorrectCopyIdsOf(long workspaceId, Collection<UUID> feedbackIds) {
        return rows.incorrectCopyIdsOf(workspaceId, feedbackIds);
    }

    public Set<UUID> removalAskedCopyIds(long workspaceId, UUID feedbackId) {
        return rows.removalAskedCopyIds(workspaceId, feedbackId);
    }

    public boolean existsByIdAndWorkspaceIdAndRemovalAskedAtIsNotNull(UUID id, long workspaceId) {
        return rows.existsByIdAndWorkspaceIdAndRemovalAskedAtIsNotNull(id, workspaceId);
    }

    public Set<UUID> copyIdsAbout(
            long workspaceId, long developerId, Collection<UUID> feedbackIds, Collection<Long> itemIds) {
        return rows.copyIdsAbout(workspaceId, developerId, feedbackIds, itemIds);
    }

    public List<RemovableCopy> withRemovableCopy(
            long workspaceId, long developerId, Collection<UUID> feedbackIds, Collection<Long> itemIds) {
        return rows.withRemovableCopy(workspaceId, developerId, feedbackIds, itemIds);
    }

    public boolean removalAskedOfComment(long workspaceId, UUID feedbackId, String externalRef) {
        return rows.removalAskedOfComment(workspaceId, feedbackId, externalRef);
    }

    /** Whether a comment that a restore check found for this feedback belongs to other feedback on the same work. */
    public boolean otherFeedbackRecords(long workspaceId, UUID feedbackId, String externalRef) {
        return rows.otherFeedbackRecords(workspaceId, feedbackId, externalRef);
    }

    public boolean hasWriteFence(long workspaceId, UUID feedbackId) {
        return rows.hasWriteFence(workspaceId, feedbackId);
    }

    public List<String> otherWriteMarkers(long workspaceId, Collection<Long> itemIds, UUID feedbackId) {
        return rows.otherWriteMarkers(workspaceId, itemIds, feedbackId);
    }

    public List<UUID> writeFencedFeedbackIds(long workspaceId, UUID[] feedbackIds) {
        return rows.writeFencedFeedbackIds(workspaceId, feedbackIds);
    }

    public Optional<Instant> runningAttemptStartedAt(long workspaceId, long developerId, UUID turnId, int attempt) {
        return rows.runningAttemptStartedAt(workspaceId, developerId, turnId, attempt);
    }

    public int claimConversation(long workspaceId, UUID feedbackId, UUID copyId, UUID turnId) {
        return rows.claimConversation(workspaceId, feedbackId, copyId, turnId);
    }

    public Optional<String> completedConversationText(long workspaceId, UUID turnId, UUID entryId, UUID feedbackId) {
        return rows.completedConversationText(workspaceId, turnId, entryId, feedbackId);
    }

    public int recordConversationDelivered(
            long workspaceId, UUID feedbackId, UUID copyId, UUID turnId, UUID entryId, Instant at) {
        return rows.recordConversationDelivered(workspaceId, feedbackId, copyId, turnId, entryId, at);
    }

    public int recordConversationOutcome(
            long workspaceId,
            UUID feedbackId,
            UUID copyId,
            UUID turnId,
            String state,
            @Nullable String reason,
            String readback,
            @Nullable String detail) {
        return rows.recordConversationOutcome(workspaceId, feedbackId, copyId, turnId, state, reason, readback, detail);
    }

    public List<UnsettledClaim> findUnsettledConversationClaims(
            long workspaceId, UUID turnId, Instant since, Instant until) {
        return rows.findUnsettledConversationClaims(workspaceId, turnId, since, until);
    }

    public boolean hasNewerSummaryReceipt(long workspaceId, UUID feedbackId, String externalRef) {
        return rows.hasNewerSummaryReceipt(workspaceId, feedbackId, externalRef);
    }

    public List<UUID> findResolvedByHephaestus(long workspaceId, Collection<UUID> copyIds) {
        return rows.findResolvedByHephaestus(workspaceId, copyIds);
    }

    public List<UUID> findClosedAsFixed(long workspaceId, Collection<UUID> copyIds) {
        return rows.findClosedAsFixed(workspaceId, copyIds);
    }

    public Set<UUID> incorrectCopyIds(long workspaceId, UUID feedbackId) {
        return incorrectCopyIdsOf(workspaceId, List.of(feedbackId));
    }
    /** The copies of this feedback that may not stand on the work: on a result marked incorrect, or asked to be removed. */
    public Set<UUID> copyIdsToRemove(long workspaceId, UUID feedbackId) {
        var ids = new HashSet<>(incorrectCopyIds(workspaceId, feedbackId));
        ids.addAll(removalAskedCopyIds(workspaceId, feedbackId));
        return ids;
    }

    public int oweRemoval(long workspaceId, UUID feedbackId, UUID copyId) {
        if (!rows.existsByIdAndWorkspaceIdAndRemovalAskedAtIsNotNull(copyId, workspaceId)) return 0;
        clearCorrectionReasons(workspaceId, feedbackId, List.of(copyId));
        return corrections.oweRemoval(workspaceId, feedbackId, copyId);
    }

    public int beginWrite(
            long workspaceId,
            UUID feedbackId,
            UUID copyId,
            Instant startedAt,
            @Nullable String editedRef,
            @Nullable String editedUrl) {
        lockByFeedbackId(workspaceId, feedbackId);
        if (rows.existsByIdAndWorkspaceIdAndRemovalAskedAtIsNotNull(copyId, workspaceId)) return 0;
        return writes.beginWrite(workspaceId, feedbackId, copyId, startedAt, editedRef, editedUrl);
    }

    public int nameEditedComment(
            long workspaceId, UUID feedbackId, UUID copyId, String editedRef, @Nullable String editedUrl) {
        return writes.nameEditedComment(workspaceId, feedbackId, copyId, editedRef, editedUrl);
    }

    public int confirmPosted(
            long workspaceId,
            UUID feedbackId,
            UUID copyId,
            Instant postedAt,
            @Nullable String externalRef,
            @Nullable String externalUrl,
            String kind,
            @Nullable String threadRef) {
        lockByFeedbackId(workspaceId, feedbackId);
        int changed = writes.confirmPosted(
                workspaceId,
                feedbackId,
                copyId,
                postedAt,
                new CommentPlacements.Location(externalRef, externalUrl, threadRef));
        if (changed > 0 && kind.equals("FILE_NOTE")) rows.fileNote(workspaceId, copyId);
        return changed;
    }

    /** A restore can find a post that a mark or a removal request has since held back. */
    public void planFound(FeedbackCopy copy, String marker) {
        long workspaceId = copy.getWorkspaceId();
        var ids = List.of(copy.getId());
        if (plans.restoreUnsent(workspaceId, copy.getFeedbackId(), ids) == 1) {
            rows.reason(workspaceId, ids, null);
            placements.mark(workspaceId, copy.getId(), marker);
        }
    }

    public int recoverPosted(
            long workspaceId, UUID feedbackId, UUID copyId, DeliveryMarkers.Marker marker, Instant observedAt) {
        lockByFeedbackId(workspaceId, feedbackId);
        int changed = placements.recoverPosted(workspaceId, feedbackId, copyId, marker, observedAt);
        if (changed > 0 && marker.noteForm() == DeliveryMarkers.NoteForm.FILE) rows.fileNote(workspaceId, copyId);
        return changed;
    }

    public int recordAbsent(long workspaceId, UUID feedbackId, UUID copyId, String error) {
        return writes.recordAbsent(workspaceId, feedbackId, copyId, error);
    }

    public int recordNotWritten(long workspaceId, UUID feedbackId, UUID copyId, String error) {
        return writes.recordNotWritten(workspaceId, feedbackId, copyId, error);
    }

    public int recordUnrecordedWriteSent(long workspaceId, UUID feedbackId, Instant at) {
        return writes.recordUnrecordedWriteSent(workspaceId, feedbackId, at);
    }

    public int recordWriteSent(long workspaceId, UUID feedbackId, Instant at) {
        return writes.recordWriteSent(workspaceId, feedbackId, at);
    }

    public int planRefused(long workspaceId, UUID feedbackId, UUID copyId) {
        lockByFeedbackId(workspaceId, feedbackId);
        boolean removed = rows.existsByIdAndWorkspaceIdAndRemovalAskedAtIsNotNull(copyId, workspaceId);
        int changed = writes.planRefused(workspaceId, feedbackId, copyId, removed);
        if (changed > 0) rows.reason(workspaceId, List.of(copyId), removed ? "REACTED_DISAGREE" : null);
        return changed;
    }

    public int withholdNotWritten(long workspaceId, UUID feedbackId, UUID copyId, String reason) {
        lockByFeedbackId(workspaceId, feedbackId);
        int changed = plans.withholdNotWritten(workspaceId, feedbackId, copyId);
        if (changed > 0) rows.reason(workspaceId, List.of(copyId), reason);
        return changed;
    }

    public int retryNotWritten(long workspaceId, UUID feedbackId) {
        lockByFeedbackId(workspaceId, feedbackId);
        return plans.retryNotWritten(
                workspaceId,
                feedbackId,
                removalAskedCopyIds(workspaceId, feedbackId).toArray(UUID[]::new));
    }

    public void askCorrectionAgain(long workspaceId, UUID feedbackId, Collection<UUID> copyIds) {
        clearCorrectionReasons(workspaceId, feedbackId, copyIds);
        corrections.askCorrectionAgain(workspaceId, feedbackId, copyIds);
    }

    private List<FeedbackCopy> clearCorrectionReasons(
            long workspaceId, UUID feedbackId, @Nullable Collection<UUID> selected) {
        var held = lockByFeedbackId(workspaceId, feedbackId);
        var ids = held.stream()
                .filter(c -> selected == null || selected.contains(c.getId()))
                .filter(c -> c.getState() == FeedbackCopyState.POSTED || c.getState() == FeedbackCopyState.RETRACTED)
                .filter(c -> c.getStopReason() != null)
                .map(FeedbackCopy::getId)
                .toList();
        if (!ids.isEmpty()) rows.reason(workspaceId, ids, null);
        return held;
    }

    public void refuseRestore(long workspaceId, UUID feedbackId, UUID copyId, String reason) {
        if (lockByFeedbackId(workspaceId, feedbackId).stream()
                .anyMatch(copy -> copy.getId().equals(copyId) && copy.getState() == FeedbackCopyState.RETRACTED))
            rows.reason(workspaceId, List.of(copyId), reason);
    }

    public void requestRestore(long workspaceId, UUID feedbackId) {
        clearCorrectionReasons(workspaceId, feedbackId, null);
        corrections.requestRestore(workspaceId, feedbackId);
    }

    public int recordError(
            long workspaceId,
            UUID feedbackId,
            UUID copyId,
            @Nullable String reason,
            @Nullable String readback,
            @Nullable String error) {
        return corrections.recordError(workspaceId, feedbackId, copyId, reason, readback, error);
    }

    public int confirmCorrection(long workspaceId, UUID feedbackId, UUID copyId, String state) {
        var held = clearCorrectionReasons(workspaceId, feedbackId, List.of(copyId));
        int changed = corrections.confirmCorrection(workspaceId, feedbackId, copyId, state);
        if (changed == 1
                && state.equals("RETRACTED")
                && held.stream()
                        .anyMatch(copy -> copy.getId().equals(copyId)
                                && copy.getState() == FeedbackCopyState.POSTED
                                && copy.getPostedAt() != null)) rows.expireExport(workspaceId, feedbackId, copyId);
        return changed;
    }

    public int withholdCopy(long workspaceId, UUID feedbackId, UUID copyId, String reason) {
        lockByFeedbackId(workspaceId, feedbackId);
        int changed = plans.withholdCopy(workspaceId, feedbackId, copyId);
        if (changed > 0) rows.reason(workspaceId, List.of(copyId), reason);
        return changed;
    }

    public int withholdUnwritten(long workspaceId, UUID feedbackId, UUID copyId, String reason) {
        lockByFeedbackId(workspaceId, feedbackId);
        int changed = plans.withholdUnwritten(workspaceId, feedbackId, copyId);
        if (changed > 0) rows.reason(workspaceId, List.of(copyId), reason);
        return changed;
    }

    public int recordPlannedError(
            long workspaceId, UUID feedbackId, Collection<UUID> copyIds, @Nullable String detail) {
        return plans.recordPlannedError(workspaceId, feedbackId, copyIds, detail);
    }

    public int failUnstarted(long workspaceId, UUID feedbackId, boolean keepDeleted) {
        return plans.failUnstarted(workspaceId, feedbackId, keepDeleted);
    }

    /** The caller holds the feedback rows. Lock every affected copy before any placement. */
    public void removed(long workspaceId, List<UUID> owners, List<String> references) {
        if (owners.isEmpty() || references.isEmpty()) return;
        var ids = rows.commentsToDelete(workspaceId, owners.toArray(UUID[]::new), false);
        placements.removed(workspaceId, ids.toArray(UUID[]::new), references);
    }
}
