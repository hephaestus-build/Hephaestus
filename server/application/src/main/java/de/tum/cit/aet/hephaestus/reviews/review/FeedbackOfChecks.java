package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.check.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.review.dto.FeedbackAfterReviewDTO;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * The feedback that rests on checks, for the trace of a review. The personal owns feedback and implements this read.
 *
 * <p>The read of pieces for staff can fail on its own. Call it outside a transaction, and never show a failed read as a check without
 * feedback.
 */
@NamedInterface(name = "review", propagate = false)
public interface FeedbackOfChecks {
    /** Feedback after the reviews the caller admitted. Only a personal route asks for the reader's own record. */
    Map<UUID, FeedbackAfterReviewDTO> afterReviews(long workspaceId, Collection<UUID> reviewIds, boolean own);

    /**
     * What staff may know of the feedback on {@code checkIds}. A check that staff may not read brings no feedback, and
     * feedback in a conversation is absent, also that it exists (ADR 0125).
     *
     * @param access which quoted work the reader may open now
     */
    List<Piece> forStaff(long workspaceId, Collection<UUID> checkIds, QuoteAccess access);

    /** One piece of feedback. {@code checkIds} names only checks that staff may read. */
    @NamedInterface(name = "review", propagate = false)
    sealed interface Piece permits OnWork, OnPracticePage {
        UUID feedbackId();

        List<UUID> checkIds();
    }

    /**
     * Feedback on the work.
     *
     * @param text the words, or null while staff may not read them or there are none
     * @param textHidden whether there are words that staff may not read
     * @param copies the copies in their order on the work. A copy that staff may not know of is absent.
     */
    @NamedInterface(name = "review", propagate = false)
    record OnWork(
            UUID feedbackId,
            List<UUID> checkIds,
            State state,
            @Nullable Instant deliveredAt,
            @Nullable String text,
            boolean textHidden,
            List<Copy> copies)
            implements Piece {
        public OnWork {
            checkIds = List.copyOf(checkIds);
            copies = List.copyOf(copies);
        }
    }

    /**
     * Feedback on the practice page of a person. It is private to them, so staff learn only that it was prepared. This
     * type has no field for its state, its time or its words.
     *
     * @param checkIds only checks that the caller asked about. Feedback can also rest on checks of other work, and
     *     staff do not learn which checks were put together for one person.
     */
    @NamedInterface(name = "review", propagate = false)
    record OnPracticePage(UUID feedbackId, List<UUID> checkIds) implements Piece {
        public OnPracticePage {
            checkIds = List.copyOf(checkIds);
        }
    }

    /** One comment on the work. {@code url} is present only for a comment that is posted now. */
    @NamedInterface(name = "review", propagate = false)
    record Copy(
            Kind kind,
            CopyState state,
            @Nullable Instant postedAt,
            @Nullable String url) {}

    @NamedInterface(name = "review", propagate = false)
    enum State {
        /** History only: the feedback waited for an admin, before Approve first ended. */
        AWAITING_APPROVAL,
        READY,
        DELIVERED,
        /** Sent, and nothing proves whether it arrived. */
        UNCONFIRMED,
        WITHHELD,
        /** History only: an admin rejected the draft, before Approve first ended. */
        REJECTED,
        REPLACED,
        FAILED
    }

    @NamedInterface(name = "review", propagate = false)
    enum Kind {
        SUMMARY,
        LINE_NOTE,
        FILE_NOTE
    }

    @NamedInterface(name = "review", propagate = false)
    enum CopyState {
        /** Not sent yet. */
        WAITING,
        /** A write or a restore started, and nothing proves whether the comment reached the work. */
        UNKNOWN,
        POSTED,
        NOT_POSTED,
        /** The comment is gone, or it only says that it was withdrawn. It never says who removed it or why. */
        REMOVED
    }
}
