package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.FeedbackDecision;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCardCopyState;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCardDTO.CopyNoteDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCardDTO.CopyWordsDTO;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * What the rules of a card read about the rows of the copies, read once for all of them, and those rules (CARD-COMMANDS
 * § 3.4 and § 11). {@link FeedbackCardService} brings every row.
 */
record FeedbackCardFacts(
        Map<UUID, List<FeedbackCopy>> copiesById,
        Map<UUID, List<FeedbackCopy>> editedById,
        Map<UUID, List<FeedbackDecision>> decisionsById,
        Set<UUID> withdrawn,
        Set<UUID> incorrectCopies,
        Map<UUID, FeedbackSend> sendsById,
        Set<UUID> outrun) {

    private static final Set<FeedbackDecisionAction> WITHDRAW_OR_RESTORE =
            EnumSet.of(FeedbackDecisionAction.WITHDRAW, FeedbackDecisionAction.RESTORE);

    /** The states of a copy that reached the work: posted, retracted, or written with an unknown result (G3). */
    static final Set<FeedbackCopyState> REACHED_WORK =
            EnumSet.of(FeedbackCopyState.POSTED, FeedbackCopyState.RETRACTED, FeedbackCopyState.WRITE_STARTED);

    /** What the copy's rows decide about its card: the state, and the time and reason that the state states. */
    record Status(
            FeedbackCardCopyState state,
            @Nullable Instant at,
            @Nullable String reason) {

        static Status of(FeedbackCardCopyState state) {
            return new Status(state, null, null);
        }

        static Status timed(FeedbackCardCopyState state, @Nullable Instant at) {
            return new Status(state, at, null);
        }
    }

    List<FeedbackCopy> copies(Feedback row) {
        return copiesById.getOrDefault(row.getId(), List.of());
    }

    /**
     * The copies that the card shows on the work. After a withdrawal, a retracted copy whose restore the provider
     * did not confirm is one of them, because its words can be back.
     */
    List<FeedbackCopy> onWork(Feedback row) {
        boolean withdrawnNow = withdrawn.contains(row.getId());
        return copies(row).stream()
                .filter(copy -> !copy.deletedOnWork())
                .filter(copy ->
                        copy.getState() == FeedbackCopyState.POSTED || (withdrawnNow && copy.restoreUnconfirmed()))
                .toList();
    }

    /** The comments that this edit has not changed: they are on the work with the words of the copy that it edits. */
    List<FeedbackCopy> unchanged(Feedback edit) {
        var changed = copies(edit).stream()
                .filter(copy -> copy.getPostedAt() != null)
                .map(FeedbackCopy::getPosition)
                .collect(Collectors.toSet());
        return editedById.getOrDefault(edit.getId(), List.of()).stream()
                .filter(copy -> !copy.deletedOnWork()
                        && copy.getState() == FeedbackCopyState.POSTED
                        && !changed.contains(copy.getPosition()))
                .toList();
    }

    /**
     * Whether the row is an edit that is not confirmed on each comment: its send runs or waits, or it ended and left
     * the result of a write unknown. The comments are on the work either way.
     */
    boolean editing(Feedback row) {
        return ((row.getState() == FeedbackState.READY && openSend(row).isPresent())
                        || row.getState() == FeedbackState.UNCONFIRMED)
                && !withdrawn.contains(row.getId())
                && !unchanged(row).isEmpty();
    }

    /** Newest first. */
    List<FeedbackDecision> decisions(Feedback row) {
        return decisionsById.getOrDefault(row.getId(), List.of());
    }

    /** The send of the copy that is pending or running. */
    Optional<FeedbackSend> openSend(Feedback row) {
        return Optional.ofNullable(sendsById.get(row.getId()))
                .filter(send -> send.getState() != FeedbackSendState.DONE);
    }

    /**
     * Whether a send of the copy is pending or running and can still write: a send that a newer send outran before
     * its first write never writes ({@link FeedbackCopyWalk#outrun}).
     */
    boolean runningSend(Feedback row) {
        return openSend(row).isPresent() && !outrun.contains(row.getId());
    }

    /**
     * Whether the copy keeps its card on the page, past the closed-card window, a narrowed mode or missing evidence: a
     * send of it runs, or it is on the work. The row that replaced a copy keeps its own card. A copy that is withdrawn,
     * or whose removal the person asked for, counts only while another try can still take it off the work, and an edit
     * only once each write is known.
     */
    boolean live(FeedbackCardCopyState state, Feedback row) {
        return runningSend(row)
                || (state == FeedbackCardCopyState.POSTED
                        && row.getState() != FeedbackState.REPLACED
                        && !editing(row)
                        && (!withdrawn.contains(row.getId()) || removalRetryable(row)))
                || (state == FeedbackCardCopyState.REMOVAL_ASKED && removalRetryable(row));
    }

    private boolean removalRetryable(Feedback row) {
        return copies(row).stream().anyMatch(FeedbackCopy::removalRetryable);
    }

    /**
     * Whether the person can answer this on-work feedback now: the person could read it on the work, nobody withdrew
     * it, and its first post has ended, so that the card links to each comment that an answer is about. While a send can
     * still make a removal, which the person asked for or staff retry, there is nothing to ask again. When that send
     * ends and a comment is still on the work, the person can answer again.
     */
    boolean answerable(FeedbackCardCopyState state, Feedback row) {
        return state != FeedbackCardCopyState.REMOVED
                && row.getDeliveredAt() != null
                && !withdrawn.contains(row.getId())
                && !(state == FeedbackCardCopyState.REMOVAL_ASKED
                        && openSend(row).isPresent())
                && openSend(row)
                        .filter(send -> send.getAction() == FeedbackSendAction.POST)
                        .isEmpty();
    }

    /**
     * The rules of CARD-COMMANDS § 3.4 with § 11 G2, G3, G6 and G7, in order; the first that matches decides. A state
     * that {@link FeedbackState#VISIBLE_TO_DEVELOPER} keeps from the person reads as no copy.
     */
    Status status(Feedback row, long developerId) {
        var own = copies(row);
        var removal = CommentRemoval.state(own);
        if (removal != null) return Status.of(removal);
        if (own.stream().anyMatch(FeedbackCopy::deletedOnWork)
                && own.stream()
                        .allMatch(copy -> copy.deletedOnWork()
                                || (copy.getState() == FeedbackCopyState.RETRACTED
                                        && !copy.restoreUnconfirmed()
                                        && incorrectCopies.contains(copy.getId()))
                                || (copy.getState() != FeedbackCopyState.PLANNED
                                        && !REACHED_WORK.contains(copy.getState())
                                        && !copy.visibilityUnknown()))) return Status.of(FeedbackCardCopyState.REMOVED);
        boolean posted = !onWork(row).isEmpty();
        // A copy still on the work reads as posted until it is retracted (G2).
        if (withdrawn.contains(row.getId()) && !posted) {
            // The person's own withdrawal, from an earlier release, stays as the person saw it, also after an admin's
            // later withdrawal (G25).
            return FeedbackVisibilityService.lastBy(decisions(row), developerId, WITHDRAW_OR_RESTORE)
                    .filter(decision -> decision.getAction() == FeedbackDecisionAction.WITHDRAW)
                    .map(decision -> Status.timed(FeedbackCardCopyState.WITHDRAWN, decision.getDecidedAt()))
                    .orElseGet(() -> Status.of(FeedbackCardCopyState.NONE));
        }
        if (editing(row)) return Status.of(FeedbackCardCopyState.POSTED);
        Instant started = own.stream()
                .map(FeedbackCopy::getWriteStartedAt)
                .filter(Objects::nonNull)
                .min(Comparator.naturalOrder())
                .orElse(null);
        if (row.getState() == FeedbackState.UNCONFIRMED && started != null && !onlyNotFoundBesidePosted(own)) {
            return Status.timed(
                    openSend(row).isPresent() ? FeedbackCardCopyState.POSTING : FeedbackCardCopyState.READBACK_FAILED,
                    started);
        }
        if (posted) return Status.of(FeedbackCardCopyState.POSTED);
        // A restore of retracted copies: it posts while its send runs; once it ends, the withdrawal it undid stands.
        // A send restores only a copy that rests on no result marked incorrect, the corrector's own rule.
        if (own.stream().anyMatch(copy -> copy.getState() == FeedbackCopyState.RETRACTED)) {
            var restore = openSend(row)
                    .filter(send -> own.stream()
                            .anyMatch(copy -> copy.getState() == FeedbackCopyState.RETRACTED
                                    && !incorrectCopies.contains(copy.getId())));
            if (restore.isPresent()) {
                // No copy records when a restore wrote. A send that was already running takes the restore over, so
                // the card states the later of its queue time and the restore decision (G11).
                Instant queued = restore.get().getCreatedAt();
                Instant restoredAt = last(decisions(row), FeedbackDecisionAction.RESTORE)
                        .map(FeedbackDecision::getDecidedAt)
                        .filter(queued::isBefore)
                        .orElse(queued);
                return Status.timed(FeedbackCardCopyState.POSTING, restoredAt);
            }
            return last(decisions(row), FeedbackDecisionAction.WITHDRAW)
                    .filter(decision -> Objects.equals(decision.getActorAccountId(), developerId))
                    .map(decision -> Status.timed(FeedbackCardCopyState.WITHDRAWN, decision.getDecidedAt()))
                    .orElseGet(() -> Status.of(FeedbackCardCopyState.NONE));
        }
        FeedbackStopReason reason = row.getStopReason();
        return switch (row.getState()) {
            // Unconfirmed without a started write: the provider refused the write, and the send tries it again.
            case READY, UNCONFIRMED ->
                started != null
                        ? Status.timed(FeedbackCardCopyState.POSTING, started)
                        // The send stores a deadline until its first write. A repair has none.
                        : Status.timed(
                                FeedbackCardCopyState.STAGED,
                                openSend(row).map(FeedbackSend::getExpiresAt).orElse(null));
            case WITHHELD -> {
                if (reason == null || !FeedbackStopReason.SHOWN_TO_PERSON.contains(reason))
                    yield Status.of(FeedbackCardCopyState.NONE);
                yield reason == FeedbackStopReason.DEADLINE_PASSED
                        ? Status.of(FeedbackCardCopyState.DEADLINE_PASSED)
                        : new Status(FeedbackCardCopyState.WITHHELD, null, reason.name());
            }
            // An on-work send that fails sets no stop reason. A new comment that no read found is unconfirmed.
            case FAILED -> new Status(FeedbackCardCopyState.WITHHELD, null, "DELIVERY_FAILED");
            case AWAITING_APPROVAL, REJECTED, REPLACED, DELIVERED -> Status.of(FeedbackCardCopyState.NONE);
        };
    }

    /**
     * Whether the package is unconfirmed only because no read found some of its comments, while the provider confirmed
     * another one. The confirmed comments then decide the card, with their links.
     */
    private static boolean onlyNotFoundBesidePosted(List<FeedbackCopy> own) {
        return own.stream()
                        .anyMatch(copy -> copy.getState() == FeedbackCopyState.POSTED
                                || copy.getState() == FeedbackCopyState.RETRACTED)
                && own.stream()
                        .noneMatch(copy -> copy.getState() == FeedbackCopyState.WRITE_STARTED
                                || copy.getState() == FeedbackCopyState.PLANNED);
    }

    private static Optional<FeedbackDecision> last(List<FeedbackDecision> newestFirst, FeedbackDecisionAction action) {
        return newestFirst.stream()
                .filter(decision -> decision.getAction() == action)
                .findFirst();
    }

    /**
     * The words of the copies that the person's withdrawal took off the work (F8). A copy that never started its write
     * never reached the work, and the summary is there only while its copy was.
     */
    CopyWordsDTO withdrawnWords(Feedback row) {
        return ownWords(
                row,
                copies(row).stream()
                        .filter(copy -> REACHED_WORK.contains(copy.getState()))
                        .toList());
    }

    /**
     * The words of the copies that missed the deadline before their first write, on no result marked incorrect.
     */
    CopyWordsDTO missedWords(Feedback row) {
        return ownWords(
                row,
                copies(row).stream()
                        .filter(copy -> copy.getState() == FeedbackCopyState.WITHHELD
                                && copy.getStopReason() == FeedbackStopReason.DEADLINE_PASSED
                                && copy.getWriteStartedAt() == null
                                && !incorrectCopies.contains(copy.getId()))
                        .toList());
    }

    /** The words of every copy of the row. */
    CopyWordsDTO words(Feedback row) {
        return words(row, copies(row));
    }

    /** The words of these copies; the summary only while its own copy is among them. */
    private static CopyWordsDTO ownWords(Feedback row, List<FeedbackCopy> chosen) {
        var words = words(row, chosen);
        return chosen.stream().anyMatch(copy -> copy.getKind() == FeedbackCopyKind.SUMMARY)
                ? words
                : new CopyWordsDTO(null, words.notes());
    }

    private static CopyWordsDTO words(Feedback row, List<FeedbackCopy> own) {
        var notes = own.stream()
                .<CopyNoteDTO>mapMulti((copy, out) -> {
                    if (copy.getKind() == FeedbackCopyKind.LINE_NOTE)
                        out.accept(new CopyNoteDTO.LineNote(
                                FeedbackCopyKind.LINE_NOTE.name(),
                                Objects.requireNonNull(copy.getPath()),
                                Objects.requireNonNull(copy.getStartLine()),
                                Objects.requireNonNull(copy.getEndLine()),
                                copy.getSide(),
                                Objects.requireNonNull(copy.getBody())));
                    else if (copy.getKind() == FeedbackCopyKind.FILE_NOTE)
                        out.accept(new CopyNoteDTO.FileNote(
                                FeedbackCopyKind.FILE_NOTE.name(),
                                Objects.requireNonNull(copy.getPath()),
                                Objects.requireNonNull(copy.getBody())));
                })
                .toList();
        // A copy's summary posts its feedback's body, and a copy whose notes say everything has none (G8).
        return new CopyWordsDTO(row.getBody(), notes);
    }
}
