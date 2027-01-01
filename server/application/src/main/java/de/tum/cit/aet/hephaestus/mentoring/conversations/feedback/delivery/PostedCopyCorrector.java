package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.context.commands.spi.InlineCommentWriter;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryComment;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryCommentWriter;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryReceipt;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopyReadback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.MarkRemovalScope;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.CopyCorrectionTransactions.CorrectionAdmission;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PostedCopyCorrector {
    private final FeedbackCopyRepository copies;
    private final FeedbackVisibilityService visibility;
    private final List<SummaryCommentWriter> summaries;
    private final List<InlineCommentWriter> notes;
    private final CopyCorrectionTransactions transactions;
    private final FeedbackTargetResolver targets;

    boolean hasRemoval(FeedbackSendTransactions.Attempt attempt, ActionAttempt owner) {
        var row = attempt.feedback();
        var marked = copies.incorrectCopyIds(row.getWorkspaceId(), row.getId());
        boolean withdrawn = visibility.withdrawn(row.getWorkspaceId(), row.getId());
        boolean onlyMarked = MarkRemovalScope.onlyMarked(owner);
        return attempt.copies().stream()
                .anyMatch(copy -> CopyCorrectionTransactions.owesRemoval(
                        copy, marked.contains(copy.getId()), withdrawn, onlyMarked));
    }

    /**
     * Brings each posted copy to what its marks, the piece's withdrawal and the developer's removal now ask. Other
     * copies stay untouched.
     */
    public void correct(FeedbackSendTransactions.Attempt attempt, CommentTarget target, ActionAttempt owner) {
        var feedback = attempt.feedback();
        long workspaceId = feedback.getWorkspaceId();
        UUID feedbackId = feedback.getId();
        boolean onlyMarked = MarkRemovalScope.onlyMarked(owner);
        for (var copy : attempt.copies()) {
            // A mark or a removal can change while this send writes the copies before it.
            boolean marked = copies.incorrectCopyIds(workspaceId, feedbackId).contains(copy.getId());
            if (!CopyCorrectionTransactions.owesRemoval(
                    copy, marked, visibility.withdrawn(workspaceId, feedbackId), onlyMarked)) continue;
            boolean delete = copies.existsByIdAndWorkspaceIdAndRemovalAskedAtIsNotNull(copy.getId(), workspaceId);
            var admission = new AtomicReference<@Nullable CorrectionAdmission>();
            if (!owner.fence().beginWrite(() -> {
                admission.set(transactions.admitCorrection(workspaceId, feedbackId, owner, copy.getId()));
                return admission.get() == CorrectionAdmission.ADMITTED;
            })) {
                if (admission.get() == CorrectionAdmission.SKIPPED) continue;
                return;
            }
            // The place is asked for at each write: the writes before it took calls to the provider.
            if ((delete || copy.needsRemoval())
                    && reference(copy) != null
                    && delete(copy, targets.current(target), owner)) continue;
            if (reference(copy) == null
                    || (copy.getKind() == FeedbackCopyKind.SUMMARY && copy.getWriteKey() == null && !copy.located())) {
                transactions.correctionError(
                        workspaceId,
                        feedbackId,
                        owner,
                        copy.getId(),
                        null,
                        "The historical receipt cannot identify a safe provider update.");
            } else if (copy.getKind() == FeedbackCopyKind.SUMMARY) correctSummary(copy, targets.current(target), owner);
            else correctNote(copy, targets.current(target), owner);
            if (!delete) transactions.oweRemovalAskedMeanwhile(workspaceId, feedbackId, owner, copy.getId());
        }
    }

    /**
     * Deletes the comment. False when the provider can only edit it: the caller then replaces its words. The removal
     * is about the comment, so it does not matter which feedback edited it last.
     */
    private boolean delete(FeedbackCopy copy, CommentTarget target, ActionAttempt owner) {
        var matching = notes.stream()
                .filter(writer -> writer.kind().equals(target.integration().kind()))
                .toList();
        if (matching.size() != 1) return false;
        var update = matching.getFirst().delete(target, List.of(receipt(copy))).stream()
                .filter(receipt -> receipt.copyId().equals(copy.getId()))
                .findFirst()
                .orElseGet(() -> CopyUpdateReceipt.transientFailure(copy.getId(), "Deletion receipt is unavailable."));
        if (update.kind() == CopyUpdateKind.UNSUPPORTED) return false;
        apply(copy, update, owner, false);
        return true;
    }

    private static @Nullable String reference(FeedbackCopy copy) {
        return copy.located() ? copy.getEditedRef() : copy.getExternalRef();
    }

    private static CopyReceipt receipt(FeedbackCopy copy) {
        return new CopyReceipt(
                copy.getId(),
                CopyDisposition.POSTED,
                reference(copy),
                copy.located() ? copy.getEditedUrl() : copy.getExternalUrl(),
                true,
                null);
    }

    private void correctSummary(FeedbackCopy copy, CommentTarget target, ActionAttempt owner) {
        if (copies.hasNewerSummaryReceipt(
                copy.getWorkspaceId(), copy.getFeedbackId(), Objects.requireNonNull(reference(copy)))) {
            transactions.correctionError(
                    copy.getWorkspaceId(),
                    copy.getFeedbackId(),
                    owner,
                    copy.getId(),
                    null,
                    "A newer piece of feedback owns this provider reference.");
            return;
        }
        var matching = summaries.stream()
                .filter(w -> w.kind().equals(target.integration().kind()))
                .toList();
        if (matching.size() != 1) {
            unsupported(copy, owner);
            return;
        }
        var result = matching.getFirst()
                .updateSummary(
                        target,
                        new SummaryReceipt(
                                Objects.requireNonNull(reference(copy)),
                                receipt(copy).externalUrl()),
                        new SummaryComment(
                                copy.getId(),
                                "This feedback was withdrawn.",
                                copy.located() ? owner.deliveryKey() : Objects.requireNonNull(copy.getWriteKey()),
                                copy.located() ? copy.getObservedMarker() : copy.getWriteMarker(),
                                null,
                                // A withdrawal's words are not generated, so they carry no record.
                                null));
        apply(copy, result, owner, true);
    }

    private void correctNote(FeedbackCopy copy, CommentTarget target, ActionAttempt owner) {
        if (copies.hasNewerSummaryReceipt(
                copy.getWorkspaceId(), copy.getFeedbackId(), Objects.requireNonNull(reference(copy)))) {
            transactions.correctionError(
                    copy.getWorkspaceId(),
                    copy.getFeedbackId(),
                    owner,
                    copy.getId(),
                    null,
                    "A newer piece of feedback owns this provider reference.");
            return;
        }
        var matching = notes.stream()
                .filter(w -> w.kind().equals(target.integration().kind()))
                .toList();
        if (matching.size() != 1) {
            unsupported(copy, owner);
            return;
        }
        var update = matching.getFirst().retract(target, List.of(receipt(copy))).stream()
                .filter(r -> r.copyId().equals(copy.getId()))
                .findFirst();
        if (update.isPresent()) apply(copy, update.get(), owner, true);
        else
            transactions.correctionError(
                    copy.getWorkspaceId(),
                    copy.getFeedbackId(),
                    owner,
                    copy.getId(),
                    FeedbackCopyReadback.TRANSIENT,
                    " Correction receipt is unavailable.");
    }

    private void apply(FeedbackCopy copy, CopyUpdateReceipt receipt, ActionAttempt owner, boolean retraction) {
        if (!copy.getId().equals(receipt.copyId())
                || (receipt.externalRef() != null && !Objects.equals(reference(copy), receipt.externalRef())))
            throw new IllegalArgumentException("Correction must address the original copy.");
        if (retraction && receipt.kind() == CopyUpdateKind.GONE) {
            transactions.missingComment(copy.getWorkspaceId(), copy.getFeedbackId(), owner, copy.getId());
            return;
        }
        switch (receipt.kind()) {
            case EDITED, GONE ->
                transactions.correction(
                        copy.getWorkspaceId(),
                        copy.getFeedbackId(),
                        owner,
                        copy.getId(),
                        FeedbackCopyState.RETRACTED.name());
            case WRITTEN_BY_ANOTHER_ACCOUNT ->
                transactions.writtenByAnotherAccount(copy.getWorkspaceId(), copy.getFeedbackId(), owner, copy.getId());
            case UNSUPPORTED -> unsupported(copy, owner);
            case LIMITED, TRANSIENT ->
                transactions.correctionError(
                        copy.getWorkspaceId(),
                        copy.getFeedbackId(),
                        owner,
                        copy.getId(),
                        FeedbackCopyReadback.TRANSIENT,
                        " Provider correction is not confirmed.");
        }
    }

    private void unsupported(FeedbackCopy copy, ActionAttempt owner) {
        transactions.correctionError(
                copy.getWorkspaceId(),
                copy.getFeedbackId(),
                owner,
                copy.getId(),
                null,
                "This provider cannot correct the posted copy.");
    }
}
