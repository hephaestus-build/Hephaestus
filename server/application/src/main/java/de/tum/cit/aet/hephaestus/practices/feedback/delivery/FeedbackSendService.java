package de.tum.cit.aet.hephaestus.practices.feedback.delivery;

import de.tum.cit.aet.hephaestus.core.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.core.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.core.action.ActionResult;
import de.tum.cit.aet.hephaestus.core.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.core.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.settings.spi.SilentModeQuery;
import de.tum.cit.aet.hephaestus.integration.core.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.integration.core.spi.CopyWriteFence;
import de.tum.cit.aet.hephaestus.integration.core.spi.FeedbackAnchor;
import de.tum.cit.aet.hephaestus.integration.core.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.integration.core.spi.LineNote;
import de.tum.cit.aet.hephaestus.integration.core.spi.LineNoteWriter;
import de.tum.cit.aet.hephaestus.integration.core.spi.LookupPresence;
import de.tum.cit.aet.hephaestus.integration.core.spi.OnWorkPackage;
import de.tum.cit.aet.hephaestus.integration.core.spi.SummaryContent;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackGate;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackProviderReadback;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackSendQueue;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStopReason;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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

    private final FeedbackSendTransactions transactions;
    private final FeedbackTargetResolver targets;
    private final List<LineNoteWriter> notes;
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
        if (syncSources && !reconciling) gate.syncSources(workspaceId, feedbackId);
        var attempt = transactions.claim(workspaceId, feedbackId, owner);
        if (attempt == null) return new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
        boolean verifyPosted = reconciling && action == FeedbackSendAction.POST;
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
                && attempt.copies().stream()
                        .anyMatch(copy -> copy.getState() == FeedbackCopyState.WRITE_STARTED
                                || (verifyPosted && hasStartedReceipt(copy)))
                && silentMode.isSilentModeEngaged()) return new ActionResult.Defer(SILENCED);
        if (syncSources && reconciling) gate.syncSources(workspaceId, feedbackId);
        var receiptProof = new HashMap<UUID, String>();
        boolean issueCopyUnconfirmed = false;
        try {
            var target = attempt.action() == FeedbackSendAction.RETRACT
                            || attempt.copies().stream().anyMatch(copy -> copy.getWriteStartedAt() != null)
                    ? targets.resolveExisting(attempt.feedback())
                    : targets.resolve(attempt.feedback());
            // A readback only reads the provider back, below.
            var writes = new FirstWrite(owner);
            switch (attempt.action()) {
                case READBACK -> {}
                case EDIT -> editor.edit(attempt, target, owner, writes);
                case RETRACT -> corrector.correct(attempt, target, owner);
                case POST -> {
                    if (target.item().kind().value().equals("scm.pull_request")) {
                        var waiting = packageOnWork(attempt, target, owner, writes, receiptProof);
                        if (waiting != null) return waiting;
                    } else issueCopyUnconfirmed = endIssueCopies(attempt, target, owner, receiptProof);
                }
            }
            if (writes.refusedByAction()) return new ActionResult.Abandoned();
        } catch (FeedbackTargetResolver.TargetUnavailable refusal) {
            transactions.refuseTarget(workspaceId, feedbackId, owner, refusal.reason());
        } catch (RuntimeException failure) {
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
        var result = transactions.finish(workspaceId, feedbackId, owner, receiptProof);
        // The copy cannot be read back, so waiting would spend every attempt on the same answer.
        return issueCopyUnconfirmed && result instanceof ActionResult.Reread
                ? new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED)
                : result;
    }

    /**
     * An issue gets no copy on the work any more, and its provider writer reads and writes only pull and merge
     * requests. A copy from before that change ends here, with no provider call. A started write may have reached the
     * provider, so it ends unconfirmed, with its write evidence kept. A planned copy was never written, so it is
     * withheld. Returns whether a started copy ended unconfirmed.
     */
    private boolean endIssueCopies(
            FeedbackSendTransactions.Attempt attempt,
            FeedbackTarget target,
            ActionAttempt owner,
            Map<UUID, String> receiptProof) {
        boolean unconfirmed = false;
        for (var copy : attempt.copies()) {
            if (copy.getKind() != FeedbackCopyKind.SUMMARY) continue;
            if (copy.getState() == FeedbackCopyState.WRITE_STARTED) {
                transactions.unconfirmed(copy.getWorkspaceId(), copy.getFeedbackId(), owner, copy.getId());
                unconfirmed = true;
            } else if (copy.getState() == FeedbackCopyState.PLANNED)
                transactions.withholdCopies(
                        copy.getWorkspaceId(),
                        copy.getFeedbackId(),
                        owner,
                        List.of(copy.getId()),
                        FeedbackStopReason.RECIPIENT_UNAVAILABLE);
            else if (target.item().kind().value().equals("scm.issue")) {
                // An issue had only a summary. Its writer could record a receipt before the recheck ended.
                String externalRef = copy.getExternalRef();
                if (copy.getWriteStartedAt() != null && externalRef != null)
                    receiptProof.put(copy.getId(), externalRef);
            }
        }
        return unconfirmed;
    }

    /**
     * Writes the package, or reads back a write that may have reached the provider. It returns the attempt's result
     * when it stops before anything is written because the provider's head could not be read, or when readback must
     * look again later, without spending an attempt, because a write of its package may still land.
     */
    private @Nullable ActionResult packageOnWork(
            FeedbackSendTransactions.Attempt attempt,
            FeedbackTarget target,
            ActionAttempt owner,
            FirstWrite writes,
            Map<UUID, String> receiptProof) {
        long workspaceId = attempt.feedback().getWorkspaceId();
        UUID feedbackId = attempt.feedback().getId();
        var unresolved = copies(attempt, FeedbackCopyState.WRITE_STARTED);
        var planned = copies(attempt, FeedbackCopyState.PLANNED);
        var posted = copies(attempt, FeedbackCopyState.POSTED);
        // A stored receipt may have come from a different write on the same copy lane.
        boolean verifyPosted = owner.payload().hasNonNull("reconciles")
                && posted.stream().anyMatch(FeedbackSendService::hasStartedReceipt);
        // Silent Mode can engage while the send refreshes its sources or resolves its target.
        if (verifyPosted && unresolved.isEmpty() && silentMode.isSilentModeEngaged())
            return new ActionResult.Defer(SILENCED);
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
        if (unresolved.isEmpty() && planned.isEmpty() && !verifyPosted) return null;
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
        if (!unresolved.isEmpty() || verifyPosted) {
            // The submission that may have happened holds every copy written with it, posted ones included.
            var written = new ArrayList<>(posted);
            written.addAll(unresolved);
            if (!unresolved.isEmpty()) transactions.recordUnrecordedWrites(workspaceId, feedbackId, owner);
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
            for (var receipt : found) {
                if (receipt.acknowledged())
                    receiptProof.put(receipt.copyId(), Objects.requireNonNull(receipt.externalRef()));
            }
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
                transactions.refuseTarget(workspaceId, feedbackId, owner, FeedbackStopReason.REVIEWED_VERSION_CHANGED);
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
                return new ActionResult.Retry(ActionExecutor.backoff(owner.attempt()));
            }
        }
        var publication = publication(attempt, planned);
        var result = writer.postPackage(
                target, publication, new PackageFence(transactions, workspaceId, feedbackId, owner, writes));
        transactions.receipt(workspaceId, feedbackId, owner, result.receipts());
        // The copies that the refused write did not send stay planned: the outbox ends the action, and its end decides.
        if (writes.refusedByAction()) return new ActionResult.Abandoned();
        transactions.withholdCopies(
                workspaceId, feedbackId, owner, result.withheldCopyIds(), FeedbackStopReason.VOLUME_CAPPED);
        return null;
    }

    private static boolean hasStartedReceipt(FeedbackCopy copy) {
        return copy.getState() == FeedbackCopyState.POSTED && copy.getWriteStartedAt() != null;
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

    private static OnWorkPackage publication(FeedbackSendTransactions.Attempt attempt, List<FeedbackCopy> copies) {
        var summary = copies.stream()
                .filter(copy -> copy.getKind() == FeedbackCopyKind.SUMMARY)
                .findFirst()
                .map(copy -> new SummaryContent(
                        copy.getId(),
                        Objects.requireNonNull(attempt.feedback().getBody()),
                        Objects.requireNonNull(copy.getWriteKey()),
                        Objects.requireNonNull(copy.getWriteMarker()),
                        null,
                        attempt.feedback().getProvenance()))
                .orElse(null);
        return new OnWorkPackage(
                summary,
                copies.stream()
                        .filter(copy -> copy.getKind() != FeedbackCopyKind.SUMMARY)
                        .map(FeedbackSendService::line)
                        .toList());
    }

    static LineNote line(FeedbackCopy copy) {
        return new LineNote(
                copy.getId(),
                new FeedbackAnchor(
                        Objects.requireNonNull(copy.getPath()), copy.getStartLine(), copy.getEndLine(), copy.getSide()),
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
