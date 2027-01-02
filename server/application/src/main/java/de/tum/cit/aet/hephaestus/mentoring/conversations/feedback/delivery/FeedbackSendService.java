package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentAnchor;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentBatch;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackNotSentException;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.context.commands.spi.InlineComment;
import de.tum.cit.aet.hephaestus.context.commands.spi.InlineCommentWriter;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryComment;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.CommentSides;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackSendQueue;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RestoreHold;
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

    /** How long a send whose write started waits while the restore hold blocks the provider writes that readback makes. */
    static final Duration SILENCED = Duration.ofMinutes(5);

    /** How long a send waits before it reads back a copy whose package write may still land. */
    static final Duration SETTLING = Duration.ofMinutes(5);

    private final FeedbackSendTransactions transactions;
    private final FeedbackTargetResolver targets;
    private final List<InlineCommentWriter> notes;
    private final PostedCopyCorrector corrector;
    private final FeedbackReadbackMeters readbacks;
    private final RestoreHold restoreHold;
    private final Clock clock;
    private final EarlierCommentReadback earlierComments;

    /**
     * Carries out one claimed send of a feedback: it takes comments back, or it reads back a comment whose write lost its
     * answer. It posts nothing. A comment that an earlier release planned and never wrote is withheld at the claim.
     */
    public ActionResult send(ActionAttempt owner) {
        Assert.state(
                !TransactionSynchronizationManager.isActualTransactionActive(),
                "Feedback provider writes require no active transaction");
        long workspaceId = Objects.requireNonNull(owner.workspaceId());
        UUID feedbackId = FeedbackSendQueue.feedbackOf(owner.idempotencyKey());
        var action = FeedbackSendQueue.actionOf(owner.idempotencyKey());
        if (action == FeedbackSendAction.EDIT || action == FeedbackSendAction.READBACK)
            throw new IllegalStateException("A retired feedback action is still open.");
        if (transactions.superseded(workspaceId, owner)) return new ActionResult.Cancelled(ActionStopReason.SUPERSEDED);
        boolean checkEarlierComment =
                owner.payload().path(FeedbackSendQueue.CHECK_EARLIER_COMMENT).asBoolean(false);
        if (checkEarlierComment) {
            var attempt = transactions.claim(workspaceId, feedbackId, owner);
            if (attempt == null) return new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
            try {
                earlierComments.read(attempt, owner);
            } catch (FeedbackTargetResolver.TargetUnavailable unavailable) {
                log.info(
                        "Earlier comment cannot be read: workspaceId={}, feedbackId={}, reason={}",
                        workspaceId,
                        feedbackId,
                        unavailable.reason());
            } catch (FeedbackNotSentException unreachable) {
                log.info(
                        "Earlier comment cannot be read, the work is out of reach: workspaceId={}, feedbackId={}",
                        workspaceId,
                        feedbackId);
            }
            var outcome = transactions.finish(workspaceId, feedbackId, owner);
            return outcome instanceof ActionResult.Reread
                    ? new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED)
                    : outcome;
        }
        var attempt = transactions.claim(workspaceId, feedbackId, owner);
        if (attempt == null) return new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
        // Readback deletes a package's leftover draft, a write that the restore hold refuses. The send waits without
        // spending an attempt, so lifting the restore hold settles it.
        if (attempt.action() != FeedbackSendAction.RETRACT
                && attempt.copies().stream().anyMatch(copy -> copy.getState() == FeedbackCopyState.WRITE_STARTED)
                && restoreHold.isUp()) return new ActionResult.Defer(SILENCED);
        if (action == FeedbackSendAction.RETRACT && !corrector.hasRemoval(attempt, owner))
            return transactions.finish(workspaceId, feedbackId, owner);
        boolean issueCopyUnconfirmed = false;
        if (action == FeedbackSendAction.POST
                && copies(attempt, FeedbackCopyState.WRITE_STARTED).isEmpty())
            return transactions.finish(workspaceId, feedbackId, owner);
        try {
            var target = targets.resolve(attempt.feedback());
            switch (attempt.action()) {
                case EDIT, READBACK -> throw new IllegalStateException("A retired feedback action is still open.");
                case RETRACT -> corrector.correct(attempt, target, owner);
                case POST -> {
                    if (new ItemKind(target.item().kind()).isChange()) {
                        var waiting = readBack(attempt, target, owner);
                        if (waiting != null) return waiting;
                    } else issueCopyUnconfirmed = endIssueCopies(attempt, owner);
                }
            }
        } catch (FeedbackTargetResolver.TargetUnavailable refusal) {
            if (action == FeedbackSendAction.RETRACT) transactions.error(workspaceId, feedbackId, owner);
            else transactions.refuseTarget(workspaceId, feedbackId, owner, refusal.reason());
        } catch (OutboundEgressSuppressedException held) {
            // The guard stopped the write before it left, so the send waits until writes may go out again.
            return new ActionResult.Defer(SILENCED);
        } catch (RuntimeException failure) {
            transactions.error(workspaceId, feedbackId, owner);
            log.warn("Feedback send did not settle: workspaceId={}, feedbackId={}", workspaceId, feedbackId);
        }
        var result = transactions.finish(workspaceId, feedbackId, owner);
        // The copy cannot be read back, so waiting would spend every attempt on the same answer.
        return issueCopyUnconfirmed && result instanceof ActionResult.Reread
                ? new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED)
                : result;
    }

    /**
     * An issue gets no copy on the work any more, and its provider writer reads and writes only pull and merge
     * requests. A copy from before that change ends here, with no provider call. A started write may have reached the
     * provider, so it ends unconfirmed, with its write evidence kept. Returns whether a copy ended unconfirmed.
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
            }
        }
        return unconfirmed;
    }

    /**
     * Reads back a write that may have reached the provider. It returns the attempt's result when it must look again
     * later, because a write of the package may still land or because the restore hold blocks the provider writes.
     */
    private @Nullable ActionResult readBack(
            FeedbackSendTransactions.Attempt attempt, CommentTarget target, ActionAttempt owner) {
        long workspaceId = attempt.feedback().getWorkspaceId();
        UUID feedbackId = attempt.feedback().getId();
        // The restore hold can engage while the send resolves its target. Readback can delete a leftover draft, a write
        // that
        // The restore hold refuses.
        if (restoreHold.isUp()) return new ActionResult.Defer(SILENCED);
        var unresolved = copies(attempt, FeedbackCopyState.WRITE_STARTED);
        var matching = notes.stream()
                .filter(writer -> writer.kind().equals(target.integration().kind()))
                .toList();
        if (matching.size() != 1) return null;
        // The submission that may have happened holds every copy written with it, posted ones included.
        var written = new ArrayList<>(copies(attempt, FeedbackCopyState.POSTED));
        written.addAll(unresolved);
        transactions.recordUnrecordedWrites(workspaceId, feedbackId, owner);
        // Absence is decided from what the provider showed when this read started, never from a later clock.
        var readAt = clock.instant();
        var found = matching.getFirst().findPosted(target, publication(attempt, written));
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
                found.stream().filter(receipt -> ids.contains(receipt.copyId())).toList());
        boolean settling = false;
        for (var copy : unresolved)
            if (found.stream().noneMatch(receipt -> receipt.copyId().equals(copy.getId())))
                settling |=
                        !transactions.absent(copy.getWorkspaceId(), copy.getFeedbackId(), owner, copy.getId(), readAt);
        return settling ? new ActionResult.Defer(SETTLING) : null;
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
