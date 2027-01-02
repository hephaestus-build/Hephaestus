package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionState;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyForm;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.ErasedFeedbackWrites;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopyReadback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackOutcomes;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackSendQueue;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackStoreService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.MarkRemovalScope;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationObservations;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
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
    private final FeedbackSendQueue sendQueue;
    private final FeedbackRepository feedback;

    /**
     * The copies are in position order. The claim locks them in id order, which a hash of the feedback decides. The
     * position is unique within a feedback.
     */
    public record Attempt(Feedback feedback, FeedbackSendAction action, List<FeedbackCopy> copies, int attempts) {
        public Attempt {
            copies = copies.stream()
                    .sorted(Comparator.comparingInt(FeedbackCopy::getPosition))
                    .toList();
        }
    }

    /**
     * The feedback and its copies as the claimed send finds them; {@code null} when the feedback is gone. Hephaestus no
     * longer posts these comments, so a planned copy is withheld here: beside a copy whose write lost its answer as
     * unconfirmed, and otherwise as a copy that missed its deadline.
     */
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
        if (action == FeedbackSendAction.POST
                && actions.holds(owner)
                && children.stream().anyMatch(copy -> copy.getState() == FeedbackCopyState.PLANNED)) {
            endPlanned(row.get(), children);
            children = copies.lockByFeedbackId(workspaceId, feedbackId);
        }
        return new Attempt(row.get(), action, children, owner.attempt());
    }

    /** Ends the planned copies of a feedback, because no send posts them any more. */
    private void endPlanned(Feedback row, List<FeedbackCopy> children) {
        long workspaceId = row.getWorkspaceId();
        UUID feedbackId = row.getId();
        if (children.stream().anyMatch(copy -> copy.getState() == FeedbackCopyState.WRITE_STARTED))
            copies.withholdPlanned(workspaceId, feedbackId, FeedbackStopReason.DELIVERY_UNCONFIRMED.name());
        // An earlier release planned a comment again that no read had found. It can have been on the work, and
        // withheld would say that Hephaestus never sent it.
        else if (children.stream()
                .anyMatch(copy -> copy.getState() == FeedbackCopyState.PLANNED && copy.getWriteStartedAt() != null))
            copies.failUnstarted(workspaceId, feedbackId, false);
        else store.withhold(row, FeedbackStopReason.DEADLINE_PASSED);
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
        var marked = retract ? copies.incorrectCopyIds(workspaceId, feedbackId) : Set.<UUID>of();
        boolean withdrawn = retract && visibility.withdrawn(workspaceId, feedbackId);
        boolean unresolved = children.stream()
                .filter(c -> !untouched.contains(c.getId()))
                .anyMatch(c -> c.getState() == FeedbackCopyState.WRITE_STARTED
                        // Another attempt meets the same account, so only a new request tries that copy again.
                        || (retract
                                && CopyCorrectionTransactions.owesRemoval(
                                        c, marked.contains(c.getId()), withdrawn, false)
                                && c.getReadback() == FeedbackCopyReadback.TRANSIENT
                                && c.getStopReason() != FeedbackStopReason.WRITTEN_BY_ANOTHER_ACCOUNT));
        var reconciled = owner.payload().path("reconciles");
        if (!unresolved && reconciled.isString())
            unresolved = !PriorWrites.resolve(actions, workspaceId, UUID.fromString(reconciled.asString()), children);
        project(row, children, unresolved, retract, retract);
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
            // The feedback was deleted while its send ran, so nothing can prove that write any more.
            ErasedFeedbackWrites.release(actions, workspaceId, List.of(feedbackId));
            return;
        }
        actions.unresolvedWithKeyPrefix(workspaceId, FeedbackSendQueue.ownerPrefix(feedbackId))
                .ifPresent(id -> PriorWrites.resolve(
                        actions, workspaceId, id, copies.lockByFeedbackId(workspaceId, feedbackId)));
        if (row.get().getComposition().path("adopted").asBoolean(false)) sendQueue.selectCorrections(row.get());
        var children = copies.lockByFeedbackId(workspaceId, feedbackId);
        if (reason == ActionStopReason.SUPERSEDED) {
            boolean replace = row.get().getState() == FeedbackState.READY
                    || row.get().getDeliveredAt() != null
                    || children.stream().anyMatch(copy -> copy.getState() == FeedbackCopyState.PLANNED);
            if (replace) store.replaceUnsent(row.get());
            // A removal can have withheld the last planned copy while this send waited.
            if (asksForCorrection(row.get(), replace ? copies.lockByFeedbackId(workspaceId, feedbackId) : children))
                sendQueue.follow(row.get());
            return;
        }
        if (reason == ActionStopReason.WORKSPACE_INACTIVE
                && row.get().getState() == FeedbackState.READY
                && children.stream().noneMatch(c -> c.getState() == FeedbackCopyState.WRITE_STARTED)) {
            store.withhold(row.get(), FeedbackStopReason.WORKSPACE_DISABLED);
            return;
        }
        if ((reason == ActionStopReason.EXPIRED || reason == ActionStopReason.RESTORE_HELD)
                && row.get().getState() == FeedbackState.READY
                && children.stream().allMatch(c -> c.getWriteStartedAt() == null && c.getPostedAt() == null)) {
            // Only a send that the review of an earlier release queued expires: its first write never started in time.
            store.withhold(
                    row.get(),
                    reason == ActionStopReason.RESTORE_HELD
                            ? FeedbackStopReason.RESTORE_HELD
                            : FeedbackStopReason.DEADLINE_PASSED);
            return;
        }
        boolean unresolved = children.stream().anyMatch(c -> c.getState() == FeedbackCopyState.WRITE_STARTED);
        if (state != ActionState.DONE) project(row.get(), children, unresolved, true, false);
        if (unresolved) return;
        // A restore check can prove only an earlier write, before any claim ended the planned copies beside it. A check
        // that found this send leaves them, because they can be on the work already.
        if (state == ActionState.DONE
                && !foundDuringRestore
                && children.stream().anyMatch(copy -> copy.getState() == FeedbackCopyState.PLANNED))
            endPlanned(row.get(), children);
        var settled = copies.lockByFeedbackId(workspaceId, feedbackId);
        if (asksForCorrection(row.get(), settled)) sendQueue.follow(row.get());
    }

    private void project(
            Feedback row, List<FeedbackCopy> children, boolean unresolved, boolean failPlanned, boolean keepDeleted) {
        long workspaceId = row.getWorkspaceId();
        UUID feedbackId = row.getId();
        boolean failed = failPlanned
                && !unresolved
                && !visibility.withdrawn(workspaceId, feedbackId)
                && copies.failUnstarted(workspaceId, feedbackId, keepDeleted) > 0;
        var projection = FeedbackSendStateMachine.project(
                row, failed ? copies.lockByFeedbackId(workspaceId, feedbackId) : children);
        outcomes.update(row, projection.state(), projection.stopReason(), projection.deliveredAt());
    }

    /**
     * Whether a mark changed or a removal was asked under this send. A copy with a recorded error had its correction
     * tried, so it asks no more, which ends the sequence of sends.
     */
    private boolean asksForCorrection(Feedback row, List<FeedbackCopy> children) {
        long workspaceId = row.getWorkspaceId();
        boolean withdrawn = visibility.withdrawn(workspaceId, row.getId());
        var marked = copies.incorrectCopyIds(workspaceId, row.getId());
        return children.stream()
                .anyMatch(c -> c.getLastError() == null
                        && CopyCorrectionTransactions.owesRemoval(c, marked.contains(c.getId()), withdrawn, false));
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
                if (copy.deletedOnWork() || untouched.contains(copy.getId())) continue;
                // A removal that a developer asked says nothing about the comments that stay. Without one, the edit of
                // a withdrawal or mark that was undone meanwhile can have reached any comment, so each keeps the error.
                if (copy.getState() == FeedbackCopyState.POSTED
                        && removalAsked
                        && !withdrawn
                        && !removed.contains(copy.getId())) continue;
                // A removal that the provider confirmed stays confirmed.
                if (copy.getState() == FeedbackCopyState.RETRACTED && !copy.restoreUnconfirmed()) continue;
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
        if (actions.holds(owner)) store.withhold(row, reason);
    }
}
