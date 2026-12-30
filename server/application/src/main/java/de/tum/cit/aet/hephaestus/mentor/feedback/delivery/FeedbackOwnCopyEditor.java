package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.delivery.spi.CommentAnchor;
import de.tum.cit.aet.hephaestus.delivery.spi.CommentCopyReader;
import de.tum.cit.aet.hephaestus.delivery.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReadRequest;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReadback;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.InlineCommentWriter;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryComment;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryCommentWriter;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryReceipt;
import de.tum.cit.aet.hephaestus.mentor.feedback.CommentSides;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FeedbackOwnCopyEditor {
    private final FeedbackCopyRepository copies;
    private final FeedbackRepository feedback;
    private final List<CommentCopyReader> readers;
    private final List<SummaryCommentWriter> summaries;
    private final List<InlineCommentWriter> notes;
    private final FeedbackSendTransactions transactions;
    private final FeedbackVisibilityService visibility;
    private final FeedbackTargetResolver targets;
    private final Clock clock;

    /**
     * Returns the limit that stopped the edit, or null if the edit did all that it can or the writes are
     * {@linkplain FirstWrite#busy() busy}. The copies that it did not start stay planned, and the next attempt goes on
     * with them.
     */
    public ProviderReply.@Nullable ThrottleException edit(
            FeedbackSendTransactions.Attempt attempt, CommentTarget target, ActionAttempt owner, FirstWrite writes) {
        var row = attempt.feedback();
        long workspace = row.getWorkspaceId();
        UUID feedbackId = row.getId();
        boolean adopted = row.getComposition().path("adopted").asBoolean(false);
        // An adopted copy edits the lost post of its own feedback. It has no predecessor whose lineage can close.
        UUID previous = adopted
                ? null
                : UUID.fromString(row.getComposition().path("editOf").asString());
        List<FeedbackCopy> owned = List.of();
        if (previous != null) {
            var previousFeedback = feedback.findByIdAndWorkspaceId(previous, workspace);
            // ADR 0184 rule 5: a deleted predecessor closed the lineage. The send's finish withholds the copies it did
            // not write. A started write needs the predecessor's copies to read it back.
            if (previousFeedback.isEmpty()
                    && attempt.copies().stream().noneMatch(copy -> copy.getState() == FeedbackCopyState.WRITE_STARTED))
                return null;
            if (previousFeedback
                    .orElseThrow()
                    .getComposition()
                    .path("humanControlled")
                    .asBoolean()) return null;
            owned = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace, previous);
        }
        var matching = readers.stream()
                .filter(reader -> reader.kind().equals(target.integration().kind()))
                .toList();
        if (matching.size() != 1) return null;
        var reader = matching.getFirst();
        for (var copy : attempt.copies()) {
            if (copy.getState() != FeedbackCopyState.PLANNED && copy.getState() != FeedbackCopyState.WRITE_STARTED)
                continue;
            boolean started = copy.getState() == FeedbackCopyState.WRITE_STARTED;
            var old = adopted ? null : previous(copy, owned);
            if ((old != null && old.deletedOnWork()) || (started && "GONE".equals(copy.getSeen()))) {
                if (started) transactions.absent(workspace, feedbackId, owner, copy.getId(), clock.instant());
                else
                    transactions.withholdCopies(
                            workspace,
                            feedbackId,
                            owner,
                            List.of(copy.getId()),
                            FeedbackStopReason.DELIVERY_UNCONFIRMED);
                continue;
            }
            var prior = old == null ? provisional(copy) : receipt(old);
            if (prior == null) continue;
            if (!started && closedToEdits(workspace, previous)) {
                // ADR 0184 rule 5: the lineage closed, so no new write is due. Withhold for that reason before a
                // provider read can withhold the copy as unconfirmed. Each copy checks again: the cutoff can pass
                // while an earlier copy is written.
                transactions.withholdCopies(
                        workspace, feedbackId, owner, List.of(copy.getId()), FeedbackStopReason.LINEAGE_CLOSED);
                continue;
            }
            if (!started && copies.removalAskedOfComment(workspace, feedbackId, prior.nativeRef())) {
                transactions.withholdCopies(
                        workspace, feedbackId, owner, List.of(copy.getId()), FeedbackStopReason.REACTED_DISAGREE);
                continue;
            }
            var comment = new FeedbackSendTransactions.EditedComment(prior.nativeRef(), prior.url());
            if (started && copy.getEditedRef() == null)
                transactions.nameEditedComment(workspace, feedbackId, owner, copy.getId(), comment);
            var readAt = clock.instant();
            var marker = started ? Objects.requireNonNull(copy.getWriteMarker()) : prior.marker();
            var reading = targets.current(target);
            CopyReadback observed;
            try {
                observed = read(reader, reading, copy, prior, marker);
                if (!started && observed.allowsEdit() && copy.getKind() != FeedbackCopyKind.SUMMARY)
                    reader.checkEditLimit(reading);
            } catch (RuntimeException failure) {
                var limit = limitOf(failure);
                if (limit == null) throw failure;
                return limit;
            }
            if (started) {
                if (observed.status().confirmed()) confirmed(copy, prior, owner);
                else if (observed.status() == CopyReadback.Status.GONE)
                    transactions.absent(workspace, feedbackId, owner, copy.getId(), readAt);
                // The old marker cannot prove whether an ambiguous edit reached the provider. Never write again.
                continue;
            }
            if (!observed.allowsEdit() || !Objects.equals(observed.anchor(), prior.anchor())) {
                // The cutoff can pass during the read; then the closed lineage is why no edit follows.
                var reason = closedToEdits(workspace, previous)
                        ? FeedbackStopReason.LINEAGE_CLOSED
                        : observed.status() == CopyReadback.Status.WRITTEN_BY_ANOTHER_ACCOUNT
                                ? FeedbackStopReason.WRITTEN_BY_ANOTHER_ACCOUNT
                                : FeedbackStopReason.DELIVERY_UNCONFIRMED;
                transactions.withholdCopies(workspace, feedbackId, owner, List.of(copy.getId()), reason);
                continue;
            }
            if (!writes.begin(() -> transactions.fenceEdit(workspace, feedbackId, owner, copy.getId(), comment))) {
                if (writes.busy()) return null;
                continue;
            }
            var editing = targets.current(target);
            CopyUpdateReceipt update;
            try {
                update = update(attempt, editing, copy, prior);
            } catch (OutboundEgressSuppressedException held) {
                // The lost post that an adopted copy edits is still on the work, so that copy stays unconfirmed.
                if (adopted)
                    transactions.unconfirmed(
                            workspace,
                            feedbackId,
                            owner,
                            copy.getId(),
                            "Hephaestus held back the edit of the copy found on the work.");
                else transactions.withholdEdit(workspace, feedbackId, owner, copy.getId(), null);
                continue;
            }
            if (!copy.getId().equals(update.copyId())
                    || (update.externalRef() != null && !prior.nativeRef().equals(update.externalRef())))
                throw new IllegalArgumentException("A quiet edit must keep its original provider reference.");
            if (update.kind() == CopyUpdateKind.LIMITED) {
                transactions.editLimited(workspace, feedbackId, owner, copy.getId());
                // The receipt has no time. The client knows it, and the read of the next attempt waits for it.
                return new ProviderReply.ThrottleException(clock.instant());
            }
            if (update.kind() == CopyUpdateKind.GONE) {
                transactions.absent(workspace, feedbackId, owner, copy.getId(), clock.instant());
                continue;
            }
            // The lost post that an adopted copy edits is still on the work, so that copy is not withheld as absent.
            if (update.kind() == CopyUpdateKind.WRITTEN_BY_ANOTHER_ACCOUNT && !adopted) {
                transactions.withholdEdit(
                        workspace, feedbackId, owner, copy.getId(), FeedbackStopReason.WRITTEN_BY_ANOTHER_ACCOUNT);
                continue;
            }
            if (update.kind() == CopyUpdateKind.EDITED && !adopted) {
                // A mutation can acknowledge the original id without proving that the new revision is visible.
                if (showsTheEdit(reader, editing, copy, prior)) {
                    confirmed(copy, prior, owner);
                    continue;
                }
            }
            transactions.unconfirmed(
                    workspace,
                    feedbackId,
                    owner,
                    copy.getId(),
                    update.kind() == CopyUpdateKind.UNSUPPORTED
                                    || update.kind() == CopyUpdateKind.WRITTEN_BY_ANOTHER_ACCOUNT
                            ? "The provider refused to edit the copy found on the work."
                            : "The provider did not confirm the corrected copy.");
        }
        return null;
    }

    private static boolean showsTheEdit(
            CommentCopyReader reader, CommentTarget target, FeedbackCopy copy, Prior prior) {
        try {
            return read(reader, target, copy, prior, Objects.requireNonNull(copy.getWriteMarker()))
                    .status()
                    .confirmed();
        } catch (RuntimeException failure) {
            if (limitOf(failure) == null) throw failure;
            return false;
        }
    }

    private static ProviderReply.@Nullable ThrottleException limitOf(RuntimeException failure) {
        return ProviderReply.causeOf(failure, ProviderReply.ThrottleException.class);
    }

    private static CopyReadback read(
            CommentCopyReader reader, CommentTarget target, FeedbackCopy copy, Prior prior, String marker) {
        var proof = reader.read(
                target,
                List.of(new CopyReadRequest(
                        copy.getId(), prior.nativeRef(), prior.threadRef(), marker, prior.anchor())));
        return proof.size() == 1 && proof.getFirst().copyId().equals(copy.getId())
                ? proof.getFirst()
                : CopyReadback.refused(copy.getId(), CopyReadback.Status.UNAVAILABLE);
    }

    private boolean closedToEdits(long workspaceId, @Nullable UUID previous) {
        return previous != null && visibility.closedToEdits(workspaceId, previous);
    }

    private CopyUpdateReceipt update(
            FeedbackSendTransactions.Attempt attempt, CommentTarget target, FeedbackCopy copy, Prior prior) {
        if (copy.getKind() == FeedbackCopyKind.SUMMARY) {
            var matching = summaries.stream()
                    .filter(writer -> writer.kind().equals(target.integration().kind()))
                    .toList();
            if (matching.size() != 1)
                return CopyUpdateReceipt.transientFailure(copy.getId(), "No quiet summary writer is available.");
            return matching.getFirst()
                    .updateSummary(
                            target,
                            new SummaryReceipt(prior.nativeRef(), prior.url()),
                            new SummaryComment(
                                    copy.getId(),
                                    Objects.requireNonNull(attempt.feedback().getBody()),
                                    Objects.requireNonNull(copy.getWriteKey()),
                                    copy.getWriteMarker(),
                                    null,
                                    attempt.feedback().getProvenance()));
        }
        var matching = notes.stream()
                .filter(writer -> writer.kind().equals(target.integration().kind()))
                .toList();
        if (matching.size() != 1)
            return CopyUpdateReceipt.transientFailure(copy.getId(), "No quiet note writer is available.");
        return matching
                .getFirst()
                .editOwn(
                        target,
                        List.of(new InlineCommentWriter.OwnedEdit(
                                new CopyReceipt(
                                        copy.getId(),
                                        CopyDisposition.POSTED,
                                        prior.nativeRef(),
                                        prior.url(),
                                        true,
                                        null,
                                        prior.threadRef()),
                                prior.key(),
                                FeedbackSendService.line(copy))))
                .stream()
                .filter(receipt -> receipt.copyId().equals(copy.getId()))
                .findFirst()
                .orElseGet(() ->
                        CopyUpdateReceipt.transientFailure(copy.getId(), "The quiet edit has no confirmed receipt."));
    }

    private void confirmed(FeedbackCopy copy, Prior prior, ActionAttempt owner) {
        transactions.receipt(
                copy.getWorkspaceId(),
                copy.getFeedbackId(),
                owner,
                List.of(new CopyReceipt(
                        copy.getId(),
                        CopyDisposition.PRESERVED_EXISTING,
                        prior.nativeRef(),
                        prior.url(),
                        true,
                        null,
                        prior.threadRef())));
    }

    private record Prior(
            String nativeRef,
            @Nullable String threadRef,
            @Nullable String url,
            String marker,
            String key,
            @Nullable CommentAnchor anchor) {}

    private static FeedbackCopy previous(FeedbackCopy copy, List<FeedbackCopy> owned) {
        return owned.stream()
                .filter(part -> part.getPosition() == copy.getPosition() && part.getKind() == copy.getKind())
                .findFirst()
                .orElseThrow();
    }

    private static @Nullable Prior receipt(FeedbackCopy old) {
        String nativeRef = old.getExternalRef();
        String marker = old.getWriteMarker();
        if (nativeRef == null || marker == null || old.getWriteKey() == null) return null;
        return new Prior(
                nativeRef,
                old.getThreadRef(),
                old.getExternalUrl(),
                marker,
                FeedbackSendService.providerWriteKey(old),
                anchor(old));
    }

    private static @Nullable Prior provisional(FeedbackCopy copy) {
        if (!copy.located()) return null;
        return new Prior(
                Objects.requireNonNull(copy.getEditedRef()),
                copy.getThreadRef(),
                copy.getEditedUrl(),
                Objects.requireNonNull(copy.getObservedMarker()),
                Objects.requireNonNull(copy.getObservedKey()),
                anchor(copy));
    }

    private static @Nullable CommentAnchor anchor(FeedbackCopy copy) {
        if (copy.getPath() == null) return null;
        return new CommentAnchor(
                copy.getPath(), copy.getStartLine(), copy.getEndLine(), CommentSides.forComment(copy.getSide()));
    }
}
