package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.InlineCommentWriter;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryComment;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryCommentWriter;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryReceipt;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyReadback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.mentor.feedback.MarkRemovalScope;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.CopyCorrectionTransactions.CorrectionAdmission;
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
            if (copy.deletedOnWork()) continue;
            if (copy.getState() != FeedbackCopyState.POSTED
                    && copy.getState() != FeedbackCopyState.RETRACTED
                    && !copy.needsRemoval()) continue;
            // Read for each copy: a mark or a removal can change while this send writes the copies before it.
            boolean delete = copies.existsByIdAndWorkspaceIdAndRemovalAskedAtIsNotNull(copy.getId(), workspaceId);
            boolean marked = copies.incorrectCopyIds(workspaceId, feedbackId).contains(copy.getId());
            if (onlyMarked && !marked) continue;
            boolean remove = delete || marked || visibility.withdrawn(workspaceId, feedbackId);
            if (!remove && CopyCorrectionTransactions.restoreBlocked(copy)) continue;
            // A restore whose answer was lost can have put the text back on the work.
            if (remove == (copy.getState() == FeedbackCopyState.RETRACTED)
                    && !(remove && copy.getReadback() == FeedbackCopyReadback.TRANSIENT)) continue;
            // Each copy is admitted in the action's write fence, after its waits: access that narrows while an
            // earlier copy is on the provider refuses a later restore.
            var admission = new AtomicReference<@Nullable CorrectionAdmission>();
            if (!owner.fence().beginWrite(() -> {
                admission.set(transactions.admitCorrection(workspaceId, feedbackId, owner, copy.getId(), !remove));
                return admission.get() == CorrectionAdmission.ADMITTED;
            })) {
                if (admission.get() == CorrectionAdmission.SKIPPED) continue;
                return;
            }
            // The place is asked for at each write: the writes before it took calls to the provider.
            if ((delete || copy.needsRemoval())
                    && reference(copy) != null
                    && delete(copy, targets.current(target), owner)) continue;
            if (copy.getExternalRef() == null
                    || (copy.getKind() == FeedbackCopyKind.SUMMARY && copy.getWriteKey() == null)) {
                transactions.correctionError(
                        workspaceId,
                        feedbackId,
                        owner,
                        copy.getId(),
                        null,
                        "The historical receipt cannot identify a safe provider update.");
            } else if (copy.getKind() == FeedbackCopyKind.SUMMARY)
                correctSummary(feedback, copy, targets.current(target), remove, owner);
            else correctNote(copy, targets.current(target), remove, owner);
            if (remove && !delete) transactions.oweRemovalAskedMeanwhile(workspaceId, feedbackId, owner, copy.getId());
        }
    }

    /**
     * Deletes the comment. False when the provider can only edit it: the caller then replaces its words. The removal
     * is about the comment, so it does not matter which feedback edited it last.
     */
    private boolean delete(FeedbackCopy copy, CommentTarget target, ActionAttempt owner) {
        var matching = notes.stream()
                .filter(writer -> writer.kind() == target.integration().kind())
                .toList();
        if (matching.size() != 1) return false;
        var update = matching.getFirst().delete(target, List.of(receipt(copy))).stream()
                .filter(receipt -> receipt.copyId().equals(copy.getId()))
                .findFirst()
                .orElseGet(() -> CopyUpdateReceipt.transientFailure(copy.getId(), "Deletion receipt is unavailable."));
        if (update.kind() == CopyUpdateKind.UNSUPPORTED) return false;
        apply(copy, update, true, owner);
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

    private void correctSummary(
            Feedback feedback, FeedbackCopy copy, CommentTarget target, boolean remove, ActionAttempt owner) {
        if (copies.hasNewerSummaryReceipt(
                copy.getWorkspaceId(), copy.getFeedbackId(), Objects.requireNonNull(copy.getExternalRef()))) {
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
                .filter(w -> w.kind() == target.integration().kind())
                .toList();
        if (matching.size() != 1) {
            unsupported(copy, owner);
            return;
        }
        String body = remove ? "This feedback was withdrawn." : Objects.requireNonNull(feedback.getBody());
        var result = matching.getFirst()
                .updateSummary(
                        target,
                        new SummaryReceipt(Objects.requireNonNull(copy.getExternalRef()), copy.getExternalUrl()),
                        new SummaryComment(
                                copy.getId(),
                                body,
                                Objects.requireNonNull(copy.getWriteKey()),
                                copy.getWriteMarker(),
                                null,
                                // A withdrawal's words are not generated, so they carry no record.
                                remove ? null : feedback.getProvenance()));
        apply(copy, result, remove, owner);
    }

    private void correctNote(FeedbackCopy copy, CommentTarget target, boolean remove, ActionAttempt owner) {
        if (copies.hasNewerSummaryReceipt(
                copy.getWorkspaceId(), copy.getFeedbackId(), Objects.requireNonNull(copy.getExternalRef()))) {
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
                .filter(w -> w.kind() == target.integration().kind())
                .toList();
        if (matching.size() != 1) {
            unsupported(copy, owner);
            return;
        }
        if (!remove && (copy.getWriteKey() == null || copy.getWriteMarker() == null || copy.getBody() == null)) {
            transactions.correctionError(
                    copy.getWorkspaceId(),
                    copy.getFeedbackId(),
                    owner,
                    copy.getId(),
                    null,
                    "The historical receipt cannot identify a safe provider update.");
            return;
        }
        var receipt = receipt(copy);
        var writer = matching.getFirst();
        var updates = remove
                ? writer.retract(target, List.of(receipt))
                : writer.restore(
                        target,
                        List.of(new InlineCommentWriter.RetractedNote(receipt, FeedbackSendService.line(copy))));
        var update =
                updates.stream().filter(r -> r.copyId().equals(copy.getId())).findFirst();
        if (update.isPresent()) apply(copy, update.get(), remove, owner);
        else
            transactions.correctionError(
                    copy.getWorkspaceId(),
                    copy.getFeedbackId(),
                    owner,
                    copy.getId(),
                    FeedbackCopyReadback.TRANSIENT,
                    " Correction receipt is unavailable.");
    }

    private void apply(FeedbackCopy copy, CopyUpdateReceipt receipt, boolean remove, ActionAttempt owner) {
        if (!copy.getId().equals(receipt.copyId())
                || (receipt.externalRef() != null && !Objects.equals(reference(copy), receipt.externalRef())))
            throw new IllegalArgumentException("Correction must address the original copy.");
        switch (receipt.kind()) {
            case EDITED, GONE -> {
                transactions.correction(
                        copy.getWorkspaceId(),
                        copy.getFeedbackId(),
                        owner,
                        copy.getId(),
                        remove || receipt.kind() == CopyUpdateKind.GONE
                                ? FeedbackCopyState.RETRACTED.name()
                                : FeedbackCopyState.POSTED.name());
                if (!remove && receipt.kind() == CopyUpdateKind.GONE)
                    transactions.correctionError(
                            copy.getWorkspaceId(),
                            copy.getFeedbackId(),
                            owner,
                            copy.getId(),
                            null,
                            "The provider copy no longer exists, so it stays retracted.");
            }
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
