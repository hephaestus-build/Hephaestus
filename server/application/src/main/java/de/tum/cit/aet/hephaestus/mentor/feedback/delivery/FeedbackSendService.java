package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.delivery.spi.CommentAnchor;
import de.tum.cit.aet.hephaestus.delivery.spi.CommentBatch;
import de.tum.cit.aet.hephaestus.delivery.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyNotSentReason;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyWriteFence;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.InlineComment;
import de.tum.cit.aet.hephaestus.delivery.spi.InlineCommentWriter;
import de.tum.cit.aet.hephaestus.delivery.spi.LiveHead;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryComment;
import de.tum.cit.aet.hephaestus.mentor.feedback.CommentSides;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackGate;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackProviderReadback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackSendQueue;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.LookupPresence;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.Assert;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FeedbackSendService {
    private static final Logger log = LoggerFactory.getLogger(FeedbackSendService.class);

    /** How long a send whose write started waits while Silent Mode holds the provider writes that readback makes. */
    static final Duration SILENCED = Duration.ofMinutes(5);

    /** How long a send waits before it reads back a copy whose package write may still land. */
    static final Duration SETTLING = Duration.ofMinutes(5);

    /**
     * How long a send waits after a provider limited it. If the limit has not ended by then, the next attempt makes the
     * reads that the limit allows, writes nothing and waits again.
     */
    static final Duration LIMITED = Duration.ofMinutes(1);

    private final FeedbackSendTransactions transactions;
    private final FeedbackTargetResolver targets;
    private final List<InlineCommentWriter> notes;
    private final PostedCopyCorrector corrector;
    private final FeedbackReadbackMeters readbacks;
    private final FeedbackProviderReadback providerReadback;
    private final FeedbackOwnCopyEditor editor;
    private final FeedbackGate gate;
    private final SilentModeQuery silentMode;
    private final Clock clock;

    /** Carries out one claimed send of a feedback to its work. */
    public ActionResult send(ActionAttempt owner) {
        Assert.state(
                !TransactionSynchronizationManager.isActualTransactionActive(),
                "Feedback provider writes require no active transaction");
        long workspaceId = Objects.requireNonNull(owner.workspaceId());
        UUID feedbackId = FeedbackSendQueue.feedbackOf(owner.idempotencyKey());
        var action = FeedbackSendQueue.actionOf(owner.idempotencyKey());
        if (transactions.superseded(workspaceId, owner)) return new ActionResult.Cancelled(ActionStopReason.SUPERSEDED);
        boolean reconciling = owner.payload().hasNonNull("reconciles");
        boolean syncSources = action == FeedbackSendAction.POST || action == FeedbackSendAction.EDIT;
        // The fence checks the sources against this server's mirror under its locks. A reconciling send checks
        // Silent Mode before it contacts the provider, including when it refreshes that mirror.
        // The send of a repeated check has no copy to write, and it names no earlier send when the outbox deleted that
        // one.
        boolean readsBack = owner.writeStarted() || !owner.payload().hasNonNull(FeedbackSendQueue.COPY_LANE);
        if (syncSources && !reconciling) syncSources(workspaceId, feedbackId, readsBack);
        var attempt = transactions.claim(workspaceId, feedbackId, owner);
        if (attempt == null) return new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
        if (reconciling)
            attempt = new FeedbackSendTransactions.Attempt(
                    attempt.feedback(),
                    attempt.action(),
                    attempt.copies().stream()
                            .filter(copy -> copy.getState() != FeedbackCopyState.PLANNED)
                            .toList(),
                    attempt.attempts());
        // Readback deletes a package's leftover draft, a write that Silent Mode refuses. The send waits without
        // spending an attempt, so lifting Silent Mode settles it.
        if (attempt.action() != FeedbackSendAction.RETRACT
                && attempt.copies().stream().anyMatch(copy -> copy.getState() == FeedbackCopyState.WRITE_STARTED)
                && silentMode.isSilentModeEngaged()) return new ActionResult.Defer(SILENCED);
        if (syncSources && reconciling) syncSources(workspaceId, feedbackId, true);
        if (action == FeedbackSendAction.RETRACT && !corrector.hasRemoval(attempt, owner))
            return transactions.finish(workspaceId, feedbackId, owner);
        boolean issueCopyUnconfirmed = false;
        var writes = new FirstWrite(owner);
        try {
            var target = attempt.actsOnTheWork()
                    ? targets.resolveExisting(attempt.feedback())
                    : targets.resolve(attempt.feedback());
            // A readback only reads the provider back, below.
            switch (attempt.action()) {
                case READBACK -> {}
                case EDIT -> {
                    var limit = editor.edit(attempt, target, owner, writes);
                    if (writes.busy()) {
                        if (!writes.started()) return new ActionResult.Retry(ActionExecutor.backoff(owner.attempt()));
                        if (owner.attempt() < FeedbackSendQueue.MAX_ATTEMPTS) return new ActionResult.Reread(LIMITED);
                        // As below, the finish of the last attempt fails the rest.
                    }
                    if (limit != null) {
                        log.info(
                                "Feedback edit waits for a limit of the provider: workspaceId={}, feedbackId={}",
                                workspaceId,
                                feedbackId);
                        if (!writes.started()) return new ActionResult.Defer(LIMITED);
                        // At the last attempt the finish fails the rest. A reread would end the action uncertain,
                        // also when the result of each started write is known.
                        if (owner.attempt() >= FeedbackSendQueue.MAX_ATTEMPTS) break;
                        // Without the finish, the rest of a started edit stays planned and its feedback unconfirmed.
                        // Each wait spends an attempt, so a limit without a known end must not end them in seconds.
                        var wait = ActionExecutor.untilEndOf(limit);
                        return new ActionResult.Reread(wait.compareTo(LIMITED) < 0 ? LIMITED : wait);
                    }
                }
                case RETRACT -> corrector.correct(attempt, target, owner);
                case POST -> {
                    if (target.item().kind().equals("scm.pull_request")) {
                        var waiting = packageOnWork(attempt, target, owner, writes);
                        if (waiting != null) return waiting;
                    } else issueCopyUnconfirmed = endIssueCopies(attempt, owner);
                }
            }
            if (writes.refusedByAction()) return new ActionResult.Abandoned();
        } catch (FeedbackTargetResolver.TargetUnavailable refusal) {
            // If the connection ends while the rest of an edit waits, nobody decided against the rest: it fails, and an
            // admin can retry it. Withheld, it would read as delivered with old words on the work. The copies tell it,
            // because the action of a retry has started no write yet.
            // A correction that cannot reach the work records that on its copies. Otherwise its end queues it again.
            if (attempt.action() == FeedbackSendAction.RETRACT
                    || (attempt.action() == FeedbackSendAction.EDIT
                            && attempt.triedBefore()
                            && refusal.reason() == FeedbackStopReason.ITEM_NOT_VISIBLE))
                transactions.error(workspaceId, feedbackId, owner);
            else transactions.refuseTarget(workspaceId, feedbackId, owner, refusal.reason());
        } catch (OutboundEgressSuppressedException held) {
            // The guard stopped the write before it left. A withdrawal waits until writes may go out again. Feedback
            // is withheld, as at the gate, so the end of Silent Mode does not post it.
            if (attempt.action() == FeedbackSendAction.RETRACT || !silentMode.isSilentModeEngaged())
                return new ActionResult.Defer(SILENCED);
            transactions.refuseTarget(workspaceId, feedbackId, owner, FeedbackStopReason.INSTANCE_SILENCED);
        } catch (RuntimeException failure) {
            // Nothing of this send is on the work yet, so the outbox tries it again and the copies stay planned.
            if (syncSources
                    && !writes.started()
                    && copies(attempt, FeedbackCopyState.WRITE_STARTED).isEmpty()
                    && TransientFailures.isTransientDatabase(failure)) throw failure;
            transactions.error(workspaceId, feedbackId, owner);
            log.warn("Feedback send did not settle: workspaceId={}, feedbackId={}", workspaceId, feedbackId);
        }
        try {
            if (attempt.action() != FeedbackSendAction.RETRACT)
                providerReadback.capture(workspaceId, feedbackId, owner);
        } catch (RuntimeException failure) {
            log.warn(
                    "Feedback readback capture failed: workspaceId={}, feedbackId={}, errorType={}",
                    workspaceId,
                    feedbackId,
                    failure.getClass().getName());
        }
        var result = transactions.finish(workspaceId, feedbackId, owner);
        // The copy cannot be read back, so waiting would spend every attempt on the same answer.
        return issueCopyUnconfirmed && result instanceof ActionResult.Reread
                ? new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED)
                : result;
    }

    /**
     * A started write is read back also when the sources of its feedback cannot be fetched, for example because the
     * workspace or its connection is suspended: their age decides nothing about a copy that may be on the work.
     */
    private void syncSources(long workspaceId, UUID feedbackId, boolean readsBack) {
        try {
            gate.syncSources(workspaceId, feedbackId);
        } catch (ItemCaptureException unavailable) {
            if (!readsBack) throw unavailable;
            log.info(
                    "Feedback readback goes on without fresh sources: workspaceId={}, feedbackId={}, cause={}",
                    workspaceId,
                    feedbackId,
                    unavailable.code().shownToStaff());
        }
    }

    /**
     * An issue gets no copy on the work any more, and its provider writer reads and writes only pull and merge
     * requests. A copy from before that change ends here, with no provider call. A started write may have reached the
     * provider, so it ends unconfirmed, with its write evidence kept. A planned copy was never written, so it is
     * withheld. Returns whether a started copy ended unconfirmed.
     */
    private boolean endIssueCopies(FeedbackSendTransactions.Attempt attempt, ActionAttempt owner) {
        boolean unconfirmed = false;
        for (var copy : attempt.copies()) {
            if (copy.getKind() != FeedbackCopyKind.SUMMARY) continue;
            if (copy.getState() == FeedbackCopyState.WRITE_STARTED) {
                transactions.unconfirmed(
                        copy.getWorkspaceId(),
                        copy.getFeedbackId(),
                        owner,
                        copy.getId(),
                        "The copy is on an issue and can no longer be read back.");
                unconfirmed = true;
            } else if (copy.getState() == FeedbackCopyState.PLANNED)
                transactions.withholdCopies(
                        copy.getWorkspaceId(),
                        copy.getFeedbackId(),
                        owner,
                        List.of(copy.getId()),
                        FeedbackStopReason.RECIPIENT_UNAVAILABLE);
        }
        return unconfirmed;
    }

    /**
     * Writes the package, or reads back a write that may have reached the provider. It returns the attempt's result
     * when it stops before anything is written because the provider's head could not be read. It spends no attempt when
     * the provider limited it before the first write, or when readback must look again later because a write of its
     * package may still land.
     */
    private @Nullable ActionResult packageOnWork(
            FeedbackSendTransactions.Attempt attempt, CommentTarget target, ActionAttempt owner, FirstWrite writes) {
        long workspaceId = attempt.feedback().getWorkspaceId();
        UUID feedbackId = attempt.feedback().getId();
        var unresolved = copies(attempt, FeedbackCopyState.WRITE_STARTED);
        var planned = copies(attempt, FeedbackCopyState.PLANNED);
        // Silent Mode can engage while the send refreshes its sources or resolves its target. Readback can delete a
        // leftover draft, a write that Silent Mode refuses.
        if (!unresolved.isEmpty() && silentMode.isSilentModeEngaged()) return new ActionResult.Defer(SILENCED);
        // While a write may have reached the provider, only readback may settle it: a planned sibling is not sent.
        if (!unresolved.isEmpty() && !planned.isEmpty()) {
            transactions.withholdCopies(
                    workspaceId,
                    feedbackId,
                    owner,
                    planned.stream().map(FeedbackCopy::getId).toList(),
                    FeedbackStopReason.DELIVERY_UNCONFIRMED);
            planned = List.of();
        }
        if (unresolved.isEmpty() && planned.isEmpty()) return null;
        var matching = notes.stream()
                .filter(writer -> writer.kind() == target.integration().kind())
                .toList();
        if (matching.size() != 1) {
            transactions.withholdCopies(
                    workspaceId,
                    feedbackId,
                    owner,
                    (unresolved.isEmpty() ? planned : unresolved)
                            .stream().map(FeedbackCopy::getId).toList(),
                    FeedbackStopReason.RECIPIENT_UNAVAILABLE);
            return null;
        }
        var writer = matching.getFirst();
        if (!unresolved.isEmpty()) {
            // The submission that may have happened holds every copy written with it, posted ones included.
            var written = new ArrayList<>(copies(attempt, FeedbackCopyState.POSTED));
            written.addAll(unresolved);
            transactions.recordUnrecordedWrites(workspaceId, feedbackId, owner);
            // Absence is decided from what the provider showed when this read started, never from a later clock.
            var readAt = clock.instant();
            var found = writer.findPosted(target, publication(attempt, written));
            for (var copy : unresolved)
                readbacks.record(
                        target.integration().kind(),
                        found == null ? LookupPresence.UNKNOWN : FeedbackReadbackMeters.outcome(found, copy.getId()));
            if (found == null) return null;
            var ids = unresolved.stream().map(FeedbackCopy::getId).toList();
            transactions.receipt(
                    workspaceId,
                    feedbackId,
                    owner,
                    found.stream()
                            .filter(receipt -> ids.contains(receipt.copyId()))
                            .toList());
            boolean settling = false;
            for (var copy : unresolved)
                if (found.stream().noneMatch(receipt -> receipt.copyId().equals(copy.getId())))
                    settling |= !transactions.absent(
                            copy.getWorkspaceId(), copy.getFeedbackId(), owner, copy.getId(), readAt);
            return settling ? new ActionResult.Defer(SETTLING) : null;
        }
        // The locked checks read this server's copy of the work, which can miss a push. The provider's head decides,
        // read once for this send. Nothing is written for a reviewed version that is no longer the head.
        var head = writer.liveHead(target);
        switch (head) {
            case CURRENT -> {
                if (planned.stream().anyMatch(copy -> copy.getLastError() != null))
                    transactions.recordHeadCheck(
                            workspaceId,
                            feedbackId,
                            owner,
                            planned.stream().map(FeedbackCopy::getId).toList(),
                            head);
            }
            case MOVED -> {
                transactions.refuseTarget(workspaceId, feedbackId, owner, FeedbackStopReason.WORK_CHANGED);
                return null;
            }
            case SOURCE_BRANCH_MISSING -> {
                transactions.refuseTarget(workspaceId, feedbackId, owner, FeedbackStopReason.SOURCE_BRANCH_MISSING);
                return null;
            }
            case REPLACED -> {
                // GitLab reuses a number only after the reviewed item was deleted: the reviewed work is gone.
                transactions.refuseTarget(workspaceId, feedbackId, owner, FeedbackStopReason.ITEM_GONE);
                return null;
            }
            case RATE_LIMITED, READ_FAILED -> {
                transactions.recordHeadCheck(
                        workspaceId,
                        feedbackId,
                        owner,
                        planned.stream().map(FeedbackCopy::getId).toList(),
                        head);
                log.info(
                        "Feedback send waits for the provider head: workspaceId={}, feedbackId={}, attempt={},"
                                + " cause={}",
                        workspaceId,
                        feedbackId,
                        owner.attempt(),
                        head);
                return head == LiveHead.RATE_LIMITED
                        ? new ActionResult.Defer(LIMITED)
                        : new ActionResult.Retry(ActionExecutor.backoff(owner.attempt()));
            }
        }
        var publication = publication(attempt, planned);
        var result = writer.postPackage(
                targets.current(target),
                publication,
                new PackageFence(transactions, workspaceId, feedbackId, owner, writes));
        // The hold comes with the first write, so no copy started: each stays planned.
        if (writes.busy()) return new ActionResult.Retry(ActionExecutor.backoff(owner.attempt()));
        transactions.receipt(workspaceId, feedbackId, owner, result.receipts());
        // The copies that the refused write did not send stay planned: the outbox ends the action, and its end decides.
        if (writes.refusedByAction()) return new ActionResult.Abandoned();
        // The writer gives this reason only before its first write.
        if (!result.receipts().isEmpty()
                && result.receipts().stream()
                        .allMatch(receipt -> receipt.notSentReason() == CopyNotSentReason.RATE_LIMITED))
            return new ActionResult.Defer(LIMITED);
        transactions.withholdCopies(
                workspaceId, feedbackId, owner, result.withheldCopyIds(), FeedbackStopReason.VOLUME_CAPPED);
        return null;
    }

    /**
     * The checks a package passes before its provider writes. A private staging write needs no lease margin; only the
     * notifying write can reach the developer, so it starts only with the margin left, and is recorded as sent. A write
     * that creates copies, and the notifying write, fence the copies inside the action's write fence.
     */
    private record PackageFence(
            FeedbackSendTransactions transactions,
            long workspaceId,
            UUID feedbackId,
            ActionAttempt owner,
            FirstWrite writes)
            implements CopyWriteFence {
        @Override
        public boolean beforeCreate(List<UUID> attempting, List<CopyReceipt> completed) {
            if (attempting.isEmpty())
                return transactions.fencePackage(workspaceId, feedbackId, owner, attempting, completed);
            return writes.begin(() -> transactions.fencePackage(workspaceId, feedbackId, owner, attempting, completed));
        }

        @Override
        public boolean beforeNotify() {
            return writes.begin(() -> transactions.fencePackage(workspaceId, feedbackId, owner, List.of(), List.of()));
        }
    }

    private static List<FeedbackCopy> copies(FeedbackSendTransactions.Attempt attempt, FeedbackCopyState state) {
        return attempt.copies().stream()
                .filter(copy -> copy.getState() == state
                        && (copy.getKind() == FeedbackCopyKind.SUMMARY
                                || copy.getKind() == FeedbackCopyKind.LINE_NOTE
                                || copy.getKind() == FeedbackCopyKind.FILE_NOTE))
                .toList();
    }

    private static CommentBatch publication(FeedbackSendTransactions.Attempt attempt, List<FeedbackCopy> copies) {
        var summary = copies.stream()
                .filter(copy -> copy.getKind() == FeedbackCopyKind.SUMMARY)
                .findFirst()
                .map(copy -> new SummaryComment(
                        copy.getId(),
                        Objects.requireNonNull(attempt.feedback().getBody()),
                        Objects.requireNonNull(copy.getWriteKey()),
                        Objects.requireNonNull(copy.getWriteMarker()),
                        null,
                        attempt.feedback().getProvenance()))
                .orElse(null);
        return new CommentBatch(
                summary,
                copies.stream()
                        .filter(copy -> copy.getKind() != FeedbackCopyKind.SUMMARY)
                        .map(FeedbackSendService::line)
                        .toList());
    }

    static InlineComment line(FeedbackCopy copy) {
        return new InlineComment(
                copy.getId(),
                new CommentAnchor(
                        Objects.requireNonNull(copy.getPath()),
                        copy.getStartLine(),
                        copy.getEndLine(),
                        CommentSides.forComment(copy.getSide())),
                Objects.requireNonNull(copy.getBody()),
                providerWriteKey(copy),
                Objects.requireNonNull(copy.getWriteMarker()),
                copy.getProvenance());
    }

    static String providerWriteKey(FeedbackCopy copy) {
        return DeliveryKeys.workMarkerOf(Objects.requireNonNull(copy.getWriteMarker()))
                .map(marker -> marker.key() + ":" + marker.part())
                .orElseGet(() -> Objects.requireNonNull(copy.getWriteKey()));
    }
}
