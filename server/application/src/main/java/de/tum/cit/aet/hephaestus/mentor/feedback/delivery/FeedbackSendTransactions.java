package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyForm;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.delivery.spi.LiveHead;
import de.tum.cit.aet.hephaestus.mentor.feedback.ErasedFeedbackWrites;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyReadback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackMarkListener;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackOutcomes;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackPublicationContext;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackSendQueue;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackStoreService;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.mentor.feedback.MarkRemovalScope;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationObservations;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FeedbackSendTransactions {
    /** How long an unresolved send waits before it reads the provider back again. */
    private static final Duration REREAD = Duration.ofSeconds(30);

    /**
     * How long after a package's latest provider write was sent readback cannot prove its copies absent. A provider
     * can complete a request long after its answer was lost: GitLab creates a draft or inserts a bulk publication's
     * summary on its own, and a database lock can hold either. Its request and statement limits end any request well
     * within this time.
     */
    public static final Duration WRITE_SETTLED = Duration.ofHours(1);

    private @Nullable EvaluationObservations evaluation;

    @Autowired(required = false)
    void observeEvaluation(EvaluationObservations observer) {
        evaluation = observer;
    }

    private final FeedbackStoreService store;
    private final FeedbackOutcomes outcomes;
    private final FeedbackCopyRepository copies;
    private final AgentActions actions;
    private final FeedbackVisibilityService visibility;
    private final Clock clock;
    private final Removals removals;
    private final FeedbackSendQueue sendQueue;
    private final ItemIndexService itemLocks;
    private final FeedbackPublicationContext publication;
    private final FeedbackRepository feedback;
    private final FeedbackMarkListener marks;

    /**
     * The copies are in position order, the order a send writes them in. The claim locks them in id order, which a
     * hash of the feedback decides, so a withdrawal that lands during the first write would otherwise spare a different
     * copy on each run. The position is unique within a feedback.
     */
    public record Attempt(Feedback feedback, FeedbackSendAction action, List<FeedbackCopy> copies, int attempts) {
        public Attempt {
            copies = copies.stream()
                    .sorted(Comparator.comparingInt(FeedbackCopy::getPosition))
                    .toList();
        }

        /**
         * Whether an earlier attempt, also one of an earlier action, wrote a copy or ended without writing it. A copy
         * that the provider did not take has no write fence, and only its readback tells of that end. A copy that ended
         * before its first write has the same readback and counts too, so its edit fails and can be retried.
         */
        boolean triedBefore() {
            return copies.stream()
                    .anyMatch(copy ->
                            copy.getWriteStartedAt() != null || copy.getReadback() == FeedbackCopyReadback.ABSENT);
        }

        /** Whether the send acts on what can be on the work already, whatever the version of the work is now. */
        boolean actsOnTheWork() {
            return switch (action) {
                case RETRACT -> true;
                case EDIT -> triedBefore();
                case POST, READBACK -> copies.stream().anyMatch(copy -> copy.getWriteStartedAt() != null);
            };
        }
    }

    /** The feedback and its copies as the claimed send finds them; {@code null} when the feedback is gone. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public @Nullable Attempt claim(long workspaceId, UUID feedbackId, ActionAttempt owner) {
        var row = feedback.lockByIdAndWorkspaceId(feedbackId, workspaceId);
        if (row.isEmpty()) return null;
        var children = copies.lockByFeedbackId(workspaceId, feedbackId);
        var action = FeedbackSendQueue.actionOf(owner.idempotencyKey());
        if (action == FeedbackSendAction.RETRACT && children.stream().anyMatch(FeedbackCopy::located)) {
            sendQueue.selectCorrections(row.get());
            children = copies.lockByFeedbackId(workspaceId, feedbackId);
        }
        return new Attempt(row.get(), action, children, owner.attempt());
    }

    /**
     * Commits the copies' write fences before any provider write. A new create first holds the work's item lock in its
     * own statement, the lock every create on the work takes; one later statement then reads the publication context
     * and any unresolved write of another review from the same snapshot. A receipt that commits after that snapshot
     * can only resolve a write this decision already saw as unresolved. The same transaction holds the developer's
     * person-data write fence and commits before the provider call, so no erasure or account change waits on the
     * provider. A refused hold withholds the feedback and returns false: the writers fail the copies for an
     * exception from here, unless the database had a short outage.
     * A new create also holds the developer's place in the workspace, so a leave comes before the check or after the
     * commit. It never waits for that hold: {@link FirstWrite.DeveloperBusy} rolls the fence back, and the send comes
     * back later.
     * A send calls it inside the action's write fence ({@link FirstWrite}), so the copies' fences commit with the
     * action's start in one transaction, or neither commits. The generation floor is locked after the feedback rows
     * so enqueue, restore and a first write take those locks in the same order.
     */
    @Transactional
    public boolean fence(
            long workspaceId,
            UUID feedbackId,
            ActionAttempt owner,
            List<UUID> attempting,
            List<CopyReceipt> completed) {
        return admit(workspaceId, feedbackId, owner, attempting, null, completed);
    }

    /** The comment that an edit changes. */
    public record EditedComment(
            String externalRef, @Nullable String externalUrl) {}

    /**
     * {@link #fence} for the edit of one comment. The copy names that comment from the start of its write, so an
     * erasure can ask for its removal also when no read can prove the edit, and when the edited feedback is gone.
     */
    @Transactional
    public boolean fenceEdit(
            long workspaceId, UUID feedbackId, ActionAttempt owner, UUID copyId, EditedComment comment) {
        return admit(workspaceId, feedbackId, owner, List.of(copyId), comment, List.of());
    }

    /**
     * Names the comment of an edit that the previous release started during an upgrade, because that release does not
     * record it. Without the comment, an edit that no read can prove holds an erasure for good.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void nameEditedComment(
            long workspaceId, UUID feedbackId, ActionAttempt owner, UUID copyId, EditedComment comment) {
        store.lock(workspaceId, feedbackId);
        if (!actions.holds(owner)) return;
        copies.nameEditedComment(workspaceId, feedbackId, copyId, comment.externalRef(), comment.externalUrl());
    }

    /** {@link #fence}'s decision, in the caller's transaction. */
    private boolean admit(
            long workspaceId,
            UUID feedbackId,
            ActionAttempt owner,
            List<UUID> attempting,
            @Nullable EditedComment edited,
            List<CopyReceipt> completed) {
        if (!attempting.isEmpty())
            publication.itemOf(workspaceId, feedbackId).ifPresent(itemId -> itemLocks.lock(workspaceId, itemId));
        var recipient = feedback.developerOf(feedbackId, workspaceId);
        if (recipient.isEmpty()) return false;
        boolean admitted = removals.holdForAccount(recipient.get(), Removals.AccountWrite.CONTENT);
        feedback.lockCorrectionFamily(workspaceId, feedbackId);
        var row = store.lock(workspaceId, feedbackId);
        if (row.getDeveloperId() != recipient.get())
            throw new IllegalStateException("The feedback changed its developer.");
        if (!actions.holds(owner)) return false;
        record(row, completed);
        if (!admitted) {
            store.withhold(row, FeedbackStopReason.PERSON_SUPPRESSED);
            return false;
        }
        if (visibility.withdrawn(workspaceId, feedbackId)) return false;
        if (row.getComposition().hasNonNull("editOf")) {
            var previous = store.lock(
                    workspaceId,
                    UUID.fromString(row.getComposition().path("editOf").asString()));
            if (visibility.withdrawn(workspaceId, previous.getId())
                    || previous.getComposition().path("humanControlled").asBoolean()) {
                store.withhold(row, FeedbackStopReason.DELIVERY_UNCONFIRMED);
                return false;
            }
            // ADR 0184 rule 5: no new write goes into a lineage that closed after the edit was decided, also not a
            // retry after a write was proven absent. A write that started and was not proven absent may be on the
            // provider, so its receipt is still recorded.
            if (visibility.closedToEdits(workspaceId, previous.getId())) {
                boolean live = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspaceId, feedbackId).stream()
                        .anyMatch(copy -> copy.getPostedAt() != null
                                || (copy.getWriteStartedAt() != null
                                        && copy.getReadback() != FeedbackCopyReadback.ABSENT));
                if (!attempting.isEmpty() || !live) {
                    for (UUID id : attempting) {
                        copies.withholdCopy(workspaceId, feedbackId, id, FeedbackStopReason.LINEAGE_CLOSED.name());
                        if (evaluation != null)
                            evaluation.record(new EvaluationObservations.Silence(
                                    workspaceId, id, FeedbackStopReason.LINEAGE_CLOSED));
                    }
                    if (!live) store.withhold(row, FeedbackStopReason.LINEAGE_CLOSED);
                    return false;
                }
            }
        }
        if (!attempting.isEmpty() && !store.hold(row)) throw new FirstWrite.DeveloperBusy();
        var refused = refusalOfUnposted(row);
        if (refused != null) {
            store.withhold(row, refused);
            return false;
        }
        var action = FeedbackSendQueue.actionOf(owner.idempotencyKey());
        if (!attempting.isEmpty() && (action == FeedbackSendAction.POST || action == FeedbackSendAction.EDIT)) {
            var refusal = publication.refusal(row);
            if (refusal.isPresent()) {
                store.withhold(row, refusal.get());
                return false;
            }
        }
        if (sendQueue.overtaken(workspaceId, owner)) return false;
        if (edited != null && copies.removalAskedOfComment(workspaceId, feedbackId, edited.externalRef())) {
            for (UUID id : attempting)
                copies.withholdCopy(workspaceId, feedbackId, id, FeedbackStopReason.REACTED_DISAGREE.name());
            return false;
        }
        // An edit of earlier feedback (editOf) changes a comment that this earlier feedback records. A comment that a
        // restore check found has no such claim: if other feedback records it, its words stay. Only this part ends,
        // because each other found comment is checked by itself.
        if (edited != null
                && row.getComposition().path("adopted").asBoolean(false)
                && copies.otherFeedbackRecords(workspaceId, feedbackId, edited.externalRef())) {
            for (UUID id : attempting)
                copies.withholdCopy(workspaceId, feedbackId, id, FeedbackStopReason.PUBLIC_HISTORY_CHANGED.name());
            return false;
        }
        for (UUID id : attempting) {
            if (copies.beginWrite(
                            workspaceId,
                            feedbackId,
                            id,
                            clock.instant(),
                            edited == null ? null : edited.externalRef(),
                            edited == null ? null : edited.externalUrl())
                    != 1) throw new IllegalStateException("A copy is no longer eligible for a write.");
        }
        var projection = FeedbackSendStateMachine.project(
                row, copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspaceId, feedbackId));
        outcomes.update(
                row, FeedbackState.UNCONFIRMED, FeedbackStopReason.DELIVERY_UNCONFIRMED, projection.deliveredAt());
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void receipt(long workspaceId, UUID feedbackId, ActionAttempt owner, List<CopyReceipt> receipts) {
        feedback.lockCorrectionFamily(workspaceId, feedbackId);
        var row = store.lock(workspaceId, feedbackId);
        if (actions.holds(owner)) {
            record(row, receipts);
            if (evaluation != null) {
                for (CopyReceipt receipt : receipts) {
                    if (receipt.externalRef() != null)
                        evaluation.record(new EvaluationObservations.DeliveryAttempt(
                                owner.id(), workspaceId, owner.attempt(), receipt.externalRef()));
                }
            }
            var projection = FeedbackSendStateMachine.project(
                    row, copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspaceId, feedbackId));
            outcomes.update(row, projection.state(), projection.stopReason(), projection.deliveredAt());
        }
    }

    private void record(Feedback row, List<CopyReceipt> receipts) {
        long workspaceId = row.getWorkspaceId();
        UUID feedbackId = row.getId();
        var unwritten = new Unwritten(row);
        for (CopyReceipt receipt : receipts) {
            var copy = copies.findByIdAndWorkspaceId(receipt.copyId(), workspaceId)
                    .filter(c -> c.getFeedbackId().equals(feedbackId))
                    .orElseThrow();
            if (copy.getState() == FeedbackCopyState.POSTED || copy.getState() == FeedbackCopyState.RETRACTED) {
                if (receipt.externalRef() != null && !Objects.equals(copy.getExternalRef(), receipt.externalRef()))
                    throw new IllegalStateException("A receipt cannot replace an existing provider reference.");
                continue;
            }
            if (receipt.disposition() != CopyDisposition.FAILED) {
                if (receipt.externalRef() == null
                        || receipt.externalRef().isBlank()
                        || copy.getState() != FeedbackCopyState.WRITE_STARTED
                        || copy.getWriteStartedAt() == null)
                    throw new IllegalArgumentException(
                            "A posted provider copy needs its committed fence and reference.");
                if (receipt.actualKind() != null
                        && ((copy.getKind() != FeedbackCopyKind.LINE_NOTE
                                        && copy.getKind() != FeedbackCopyKind.FILE_NOTE)
                                || (copy.getKind() == FeedbackCopyKind.FILE_NOTE
                                        && receipt.actualKind() != CopyForm.FILE_NOTE)))
                    throw new IllegalArgumentException("A receipt cannot change its authored copy form.");
                FeedbackCopyKind kind =
                        receipt.actualKind() == CopyForm.FILE_NOTE ? FeedbackCopyKind.FILE_NOTE : copy.getKind();
                copies.confirmPosted(
                        workspaceId,
                        feedbackId,
                        copy.getId(),
                        clock.instant(),
                        receipt.externalRef(),
                        receipt.externalUrl(),
                        kind.name(),
                        receipt.threadRef());
            } else if (receipt.notSentReason() != null) {
                String error = receipt.notSentReason().error();
                // Before the fence, failUnstarted settles the planned copy and keeps this detail.
                if (copy.getState() == FeedbackCopyState.PLANNED)
                    copies.recordPlannedError(workspaceId, feedbackId, List.of(copy.getId()), error);
                else if (copy.getState() == FeedbackCopyState.WRITE_STARTED) unwritten.settle(copy.getId(), error);
            } else
                copies.recordError(
                        workspaceId,
                        feedbackId,
                        copy.getId(),
                        FeedbackStopReason.DELIVERY_UNCONFIRMED.name(),
                        FeedbackCopyReadback.UNKNOWN.name(),
                        "Provider visibility is unknown.");
        }
        if (!receipts.isEmpty()
                && row.getComposition().hasNonNull("editOf")
                && copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspaceId, feedbackId).stream()
                        .allMatch(copy -> copy.getState() == FeedbackCopyState.POSTED)) {
            var previous = store.lock(
                    workspaceId,
                    UUID.fromString(row.getComposition().path("editOf").asString()));
            outcomes.update(previous, FeedbackState.REPLACED, null, previous.getDeliveredAt());
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void withholdCopies(
            long workspaceId, UUID feedbackId, ActionAttempt owner, List<UUID> copyIds, FeedbackStopReason reason) {
        store.lock(workspaceId, feedbackId);
        if (!actions.holds(owner)) return;
        for (UUID copyId : copyIds) {
            copies.withholdCopy(workspaceId, feedbackId, copyId, reason.name());
            if (evaluation != null) evaluation.record(new EvaluationObservations.Silence(workspaceId, copyId, reason));
        }
    }

    /** Keeps the last head check on planned copies without changing their state. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordHeadCheck(
            long workspaceId, UUID feedbackId, ActionAttempt owner, List<UUID> copyIds, LiveHead head) {
        store.lock(workspaceId, feedbackId);
        if (!actions.holds(owner)) return;
        String detail = switch (head) {
            case RATE_LIMITED -> "The provider’s rate limit blocked the head check.";
            case READ_FAILED -> "Hephaestus could not check the head of the pull or merge request.";
            case CURRENT, MOVED, SOURCE_BRANCH_MISSING, REPLACED -> null;
        };
        copies.recordPlannedError(workspaceId, feedbackId, copyIds, detail);
    }

    /** Plans a started edit again that a limit of the provider refused, because the comment still has its old words. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void editLimited(long workspaceId, UUID feedbackId, ActionAttempt owner, UUID copyId) {
        store.lock(workspaceId, feedbackId);
        if (actions.holds(owner)) copies.planRefused(workspaceId, feedbackId, copyId);
    }

    /**
     * Withholds a started edit that did not change the comment, so the comment keeps its earlier words. This edit is
     * not sent again, because a read cannot tell that it changed nothing. Without a {@code reason}, the edit was stopped
     * before it left the server, and the gate names the reason.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void withholdEdit(
            long workspaceId, UUID feedbackId, ActionAttempt owner, UUID copyId, @Nullable FeedbackStopReason reason) {
        var row = store.lock(workspaceId, feedbackId);
        if (!actions.holds(owner)) return;
        var refusal = reason == null ? store.check(row).reason() : reason;
        var named = refusal == null ? FeedbackStopReason.DELIVERY_UNCONFIRMED : refusal;
        copies.withholdNotWritten(workspaceId, feedbackId, copyId, named.name());
        if (evaluation != null) evaluation.record(new EvaluationObservations.Silence(workspaceId, copyId, named));
    }

    /**
     * Ends a started write that readback cannot confirm: the copy keeps its write evidence, and it is neither posted
     * nor absent. {@code error} says why.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void unconfirmed(long workspaceId, UUID feedbackId, ActionAttempt owner, UUID copyId, String error) {
        store.lock(workspaceId, feedbackId);
        if (!actions.holds(owner)) return;
        copies.recordError(
                workspaceId,
                feedbackId,
                copyId,
                FeedbackStopReason.DELIVERY_UNCONFIRMED.name(),
                FeedbackCopyReadback.UNKNOWN.name(),
                error);
    }

    /**
     * The fence of each provider write of a staged package: {@link #fence}, and the record that the write is sent now.
     * From then on readback proves a copy absent only from a read that starts once {@link #WRITE_SETTLED} passed. Like
     * {@link #fence}, it joins the action's write fence when the write creates copies or notifies.
     */
    @Transactional
    public boolean fencePackage(
            long workspaceId,
            UUID feedbackId,
            ActionAttempt owner,
            List<UUID> attempting,
            List<CopyReceipt> completed) {
        if (!admit(workspaceId, feedbackId, owner, attempting, null, completed)) return false;
        copies.recordWriteSent(workspaceId, feedbackId, clock.instant());
        return true;
    }

    /**
     * Before a package is read back: a started copy with no recorded send time had its write sent by an earlier
     * release, at a time nobody recorded. It counts as sent now, so readback waits a full {@link #WRITE_SETTLED}.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordUnrecordedWrites(long workspaceId, UUID feedbackId, ActionAttempt owner) {
        store.lock(workspaceId, feedbackId);
        if (actions.holds(owner)) copies.recordUnrecordedWriteSent(workspaceId, feedbackId, clock.instant());
    }

    /**
     * Settles a copy that a provider read starting at {@code readAt} did not find. Returns false while a write of its
     * package may still land after that read: the copy stays unresolved, and readback looks again later. The copy can
     * have been on the work, and a person can have removed it. So it ends failed with its write fence, also when the
     * gate refuses the feedback now: withheld would say that Hephaestus never sent it.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean absent(long workspaceId, UUID feedbackId, ActionAttempt owner, UUID copyId, Instant readAt) {
        store.lock(workspaceId, feedbackId);
        if (!actions.holds(owner)) return true;
        var copy = copies.findByIdAndWorkspaceId(copyId, workspaceId)
                .filter(c -> c.getFeedbackId().equals(feedbackId))
                .orElseThrow();
        var sent = copy.getWriteSentAt();
        if (sent != null && readAt.isBefore(sent.plus(WRITE_SETTLED))) return false;
        copies.recordAbsent(workspaceId, feedbackId, copy.getId(), "The read of the work did not find the copy.");
        return true;
    }

    /**
     * Why the copies of the feedback that have no recorded post cannot be sent now, or null when they can. It asks for
     * the stop also when another copy was posted, and at the write that publishes staged copies.
     */
    private @Nullable FeedbackStopReason refusalOfUnposted(Feedback row) {
        var check = store.check(row);
        if (!check.allowed()) return Objects.requireNonNull(check.reason());
        return store.stoppedSinceReview(row) ? FeedbackStopReason.PRACTICE_STOPPED : null;
    }

    /**
     * Settles started copies that the writer knows the provider never took. The gate decides at that time: a piece it
     * refuses now ends withheld for that reason, such as a check before the final write that refused after staging; any
     * other copy failed and can be retried.
     */
    private final class Unwritten {
        private final Feedback row;
        private boolean asked;
        private @Nullable FeedbackStopReason refusal;

        Unwritten(Feedback row) {
            this.row = row;
        }

        void settle(UUID copyId, String error) {
            if (!asked) {
                refusal = refusalOfUnposted(row);
                asked = true;
            }
            if (refusal == null) copies.recordNotWritten(row.getWorkspaceId(), row.getId(), copyId, error);
            else copies.withholdNotWritten(row.getWorkspaceId(), row.getId(), copyId, refusal.name());
        }
    }

    /**
     * Settles the send's copies. While a copy's write may have reached the provider, the send reads it back again
     * later; its last attempt then ends it uncertain. The correction that a settled send may still owe is decided when
     * the action ends ({@link #ended}).
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ActionResult finish(long workspaceId, UUID feedbackId, ActionAttempt owner) {
        var row = store.lock(workspaceId, feedbackId);
        if (!actions.holds(owner)) return new ActionResult.Abandoned();
        if (sendQueue.overtaken(workspaceId, owner)) return new ActionResult.Cancelled(ActionStopReason.SUPERSEDED);
        var action = FeedbackSendQueue.actionOf(owner.idempotencyKey());
        boolean retract = action == FeedbackSendAction.RETRACT;
        var children = copies.lockByFeedbackId(workspaceId, feedbackId);
        var untouched = MarkRemovalScope.untouched(owner, row, children, copies);
        boolean unresolved = children.stream()
                .filter(c -> !untouched.contains(c.getId()))
                .anyMatch(c -> c.getState() == FeedbackCopyState.WRITE_STARTED
                        // Another attempt meets the same account, so only a new request tries that copy again.
                        || (retract
                                && !c.deletedOnWork()
                                && c.getReadback() == FeedbackCopyReadback.TRANSIENT
                                && c.getStopReason() != FeedbackStopReason.WRITTEN_BY_ANOTHER_ACCOUNT));
        var reconciled = owner.payload().path("reconciles");
        if (!unresolved && reconciled.isString())
            unresolved = !PriorWrites.resolve(actions, workspaceId, UUID.fromString(reconciled.asString()), children);
        project(
                row,
                children,
                unresolved,
                !owner.payload().hasNonNull("reconciles"),
                action == FeedbackSendAction.EDIT || retract);
        return unresolved ? new ActionResult.Reread(REREAD) : new ActionResult.Done(null);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean superseded(long workspaceId, ActionAttempt owner) {
        return sendQueue.overtaken(workspaceId, owner);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void holdCopies(long workspaceId, UUID feedbackId) {
        copies.lockByFeedbackId(workspaceId, feedbackId);
    }

    /**
     * Ends a send's domain side in the transaction that ends its action. A send whose copies are resolved queues the
     * correction of a mark that changed under it, also when it ended without settling. A decision or a mark that commits while the send runs sees the send running and leaves
     * the correction to it; deciding here, under the feedback lock and with the action already ended, sees every such
     * change. The same is true of a copy that a removed mark no longer withholds. A send that ended without settling,
     * such as one whose lease ran out on its last attempt, projects its copies. A restore check that found the send
     * recorded before this which copies are on the work, so only a copy that it did not confirm comes back with its mark.
     *
     * <p>However the send ended, the feedback's uncertain write settles here once its copies are known: the send can
     * store the last receipt and then end without {@link #finish}, or an edit can lose its lease between two
     * comments, and a write that nothing settles holds its work. The lane lets no send write while an
     * earlier write is uncertain, so a feedback has at most one.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void ended(
            long workspaceId, UUID feedbackId, ActionState state, ActionStopReason reason, boolean foundDuringRestore) {
        var row = feedback.lockByIdAndWorkspaceId(feedbackId, workspaceId);
        if (row.isEmpty()) {
            // The feedback was deleted while its edit ran, so nothing can prove that write any more.
            ErasedFeedbackWrites.release(actions, workspaceId, List.of(feedbackId));
            return;
        }
        actions.unresolvedWithKeyPrefix(workspaceId, FeedbackSendQueue.ownerPrefix(feedbackId))
                .ifPresent(id -> PriorWrites.resolve(
                        actions, workspaceId, id, copies.lockByFeedbackId(workspaceId, feedbackId)));
        // After the resolution, which needs the marker of the ended write: the record replaces it. What follows decides
        // from the state that the recorded comments gave the feedback.
        if (store.recordAdopted(row.get())) row = feedback.lockByIdAndWorkspaceId(feedbackId, workspaceId);
        var children = copies.lockByFeedbackId(workspaceId, feedbackId);
        if (reason == ActionStopReason.SUPERSEDED) {
            // A failed or unconfirmed edit can leave a replacement post waiting in the same lane.
            boolean replace = row.get().getState() == FeedbackState.READY
                    || row.get().getDeliveredAt() != null
                    || children.stream().anyMatch(copy -> copy.getState() == FeedbackCopyState.PLANNED);
            if (replace) store.replaceUnsent(row.get());
            // A removal can have withheld the last planned copy while this send waited.
            if (asksForCorrection(row.get(), replace ? copies.lockByFeedbackId(workspaceId, feedbackId) : children))
                sendQueue.follow(row.get(), FeedbackSendAction.RETRACT);
            else if (!replace) marks.restoreUnmarked(workspaceId, feedbackId);
            return;
        }
        if (reason == ActionStopReason.WORKSPACE_INACTIVE
                && row.get().getState() == FeedbackState.READY
                && children.stream().noneMatch(c -> c.getState() == FeedbackCopyState.WRITE_STARTED)) {
            store.withhold(row.get(), FeedbackStopReason.WORKSPACE_DISABLED);
            marks.restoreUnmarked(workspaceId, feedbackId);
            return;
        }
        if ((reason == ActionStopReason.EXPIRED || reason == ActionStopReason.RESTORE_HELD)
                && row.get().getState() == FeedbackState.READY
                && children.stream().allMatch(c -> c.getWriteStartedAt() == null && c.getPostedAt() == null)) {
            // Only a send that a review's seal made on its own expires: its first write never started in time.
            store.withhold(
                    row.get(),
                    reason == ActionStopReason.RESTORE_HELD
                            ? FeedbackStopReason.RESTORE_HELD
                            : FeedbackStopReason.DEADLINE_PASSED);
            marks.restoreUnmarked(workspaceId, feedbackId);
            return;
        }
        boolean unresolved = children.stream().anyMatch(c -> c.getState() == FeedbackCopyState.WRITE_STARTED);
        if (state != ActionState.DONE) project(row.get(), children, unresolved, true, false);
        if (unresolved) return;
        var settled = copies.lockByFeedbackId(workspaceId, feedbackId);
        if (asksForCorrection(row.get(), settled)) {
            sendQueue.follow(row.get(), FeedbackSendAction.RETRACT);
        } else {
            marks.restoreUnmarked(workspaceId, feedbackId);
            // A restoration queues its own send. Copies that are planned without a send still need one. But a copy
            // that a restore check left planned can be on the work, so it gets none here.
            if (state == ActionState.DONE
                    && !foundDuringRestore
                    && sendQueue
                            .current(workspaceId, feedbackId)
                            .filter(next -> next.getState() != FeedbackSendState.DONE)
                            .isEmpty()
                    && copies.lockByFeedbackId(workspaceId, feedbackId).stream()
                            .anyMatch(copy -> copy.getState() == FeedbackCopyState.PLANNED)
                    && !visibility.withdrawn(workspaceId, feedbackId)) {
                if (!sendQueue.follow(row.get(), FeedbackSendAction.POST))
                    store.withhold(row.get(), FeedbackStopReason.ITEM_NOT_VISIBLE);
            }
        }
    }

    private void project(
            Feedback row, List<FeedbackCopy> children, boolean unresolved, boolean failPlanned, boolean keepDeleted) {
        long workspaceId = row.getWorkspaceId();
        UUID feedbackId = row.getId();
        boolean withheld = false;
        // ADR 0184 rule 5: a closed lineage gets no new write, so a copy that no provider holds ends for that reason,
        // not as a failure that a retry could write again.
        if (row.getComposition().hasNonNull("editOf") && visibility.closedToEdits(workspaceId, feedbackId)) {
            var unwritten = children.stream()
                    .filter(c -> (c.getState() == FeedbackCopyState.PLANNED || c.getState() == FeedbackCopyState.FAILED)
                            && c.getExternalRef() == null
                            && c.getPostedAt() == null
                            && (c.getWriteStartedAt() == null || c.getReadback() == FeedbackCopyReadback.ABSENT))
                    .map(FeedbackCopy::getId)
                    .toList();
            for (UUID id : unwritten) {
                copies.withholdUnwritten(workspaceId, feedbackId, id, FeedbackStopReason.LINEAGE_CLOSED.name());
                if (evaluation != null)
                    evaluation.record(
                            new EvaluationObservations.Silence(workspaceId, id, FeedbackStopReason.LINEAGE_CLOSED));
            }
            withheld = !unwritten.isEmpty();
        }
        // An edit or correction leaves deleted comments for a later post. A recheck leaves all planned copies.
        boolean failed = failPlanned
                && !unresolved
                && !visibility.withdrawn(workspaceId, feedbackId)
                && copies.failUnstarted(workspaceId, feedbackId, keepDeleted) > 0;
        var projection = FeedbackSendStateMachine.project(
                row, failed || withheld ? copies.lockByFeedbackId(workspaceId, feedbackId) : children);
        outcomes.update(row, projection.state(), projection.stopReason(), projection.deliveredAt());
    }

    /**
     * Whether a mark changed or a removal was asked under this send. A copy with a recorded error had its correction
     * tried, so it asks no more, which ends the sequence of sends.
     */
    private boolean asksForCorrection(Feedback row, List<FeedbackCopy> children) {
        long workspaceId = row.getWorkspaceId();
        boolean withdrawn = visibility.withdrawn(workspaceId, row.getId());
        var removed = copies.copyIdsToRemove(workspaceId, row.getId());
        boolean remove = children.stream()
                .anyMatch(c -> c.getLastError() == null
                        && !c.deletedOnWork()
                        && (c.needsRemoval()
                                || (c.getState() == FeedbackCopyState.POSTED
                                        ? withdrawn || removed.contains(c.getId())
                                        : c.getRemovalAskedAt() != null && c.restoreUnconfirmed())));
        if (remove) return true;
        return !withdrawn
                && children.stream()
                        .anyMatch(c -> c.getState() == FeedbackCopyState.RETRACTED
                                && c.getStopReason() == null
                                && c.getLastError() == null
                                && !removed.contains(c.getId()))
                && store.check(row).allowed();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void error(long workspaceId, UUID feedbackId, ActionAttempt owner) {
        var row = store.lock(workspaceId, feedbackId);
        if (!actions.holds(owner)) return;
        var action = FeedbackSendQueue.actionOf(owner.idempotencyKey());
        if (action == FeedbackSendAction.RETRACT) {
            boolean withdrawn = visibility.withdrawn(workspaceId, feedbackId);
            var removed = copies.copyIdsToRemove(workspaceId, feedbackId);
            var children = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspaceId, feedbackId);
            boolean removalAsked = children.stream().anyMatch(c -> c.getRemovalAskedAt() != null);
            var untouched = MarkRemovalScope.untouched(owner, row, children, copies);
            for (var copy : children) {
                if (copy.deletedOnWork()
                        || untouched.contains(copy.getId())
                        || CopyCorrectionTransactions.restoreBlocked(copy)) continue;
                // A removal that a developer asked says nothing about the comments that stay. Without one, the edit of
                // a withdrawal or mark that was undone meanwhile can have reached any comment, so each keeps the error.
                if (copy.getState() == FeedbackCopyState.POSTED
                        && removalAsked
                        && !withdrawn
                        && !removed.contains(copy.getId())) continue;
                // A removal that the provider confirmed stays confirmed.
                if (copy.getState() == FeedbackCopyState.RETRACTED
                        && copy.getRemovalAskedAt() != null
                        && !copy.restoreUnconfirmed()) continue;
                if (copy.needsRemoval()
                        || copy.getState() == FeedbackCopyState.POSTED
                        || copy.getState() == FeedbackCopyState.RETRACTED)
                    copies.recordError(
                            workspaceId,
                            feedbackId,
                            copy.getId(),
                            null,
                            FeedbackCopyReadback.TRANSIENT.name(),
                            "Provider correction call did not produce an" + " acknowledgement.");
            }
            return;
        }
        if (!owner.payload().hasNonNull("reconciles"))
            copies.failUnstarted(workspaceId, feedbackId, action == FeedbackSendAction.EDIT);
        for (var copy : copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspaceId, feedbackId))
            if (copy.getState() == FeedbackCopyState.WRITE_STARTED)
                copies.recordError(
                        workspaceId,
                        feedbackId,
                        copy.getId(),
                        FeedbackStopReason.DELIVERY_UNCONFIRMED.name(),
                        FeedbackCopyReadback.UNKNOWN.name(),
                        "Provider call did not produce a confirmed receipt.");
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void refuseTarget(long workspaceId, UUID feedbackId, ActionAttempt owner, FeedbackStopReason reason) {
        var row = store.lock(workspaceId, feedbackId);
        if (actions.holds(owner) && !owner.payload().hasNonNull("reconciles")) store.withhold(row, reason);
    }
}
