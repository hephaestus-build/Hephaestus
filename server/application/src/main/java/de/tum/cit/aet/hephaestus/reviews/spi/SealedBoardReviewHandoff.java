package de.tum.cit.aet.hephaestus.reviews.spi;

import java.time.Instant;
import java.util.UUID;

/**
 * The mentor's side of a board review's seal (ADR 0165), in the seal's transaction, which holds the copy fence shared.
 * It writes the review's one {@code REVIEW_SEALED} event for the board. Whether shared work may reach a model is the
 * workspace's rule, not a member's AI choice. It calls no provider.
 */
public interface SealedBoardReviewHandoff {
    /** MANDATORY: in the seal's transaction, which holds the board ({@code Boards#hold}). */
    BoardAdmission admitBoard(SealedBoardReview sealed);

    /** The ids that the event carries: no text and no person. */
    record SealedBoardReview(
            long workspaceId, UUID reviewId, UUID jobId, long boardId, String admissionDigest, Instant sealedAt) {}

    sealed interface BoardAdmission {
        /** The event is written, or this same seal wrote it before. */
        record Admitted(UUID eventId) implements BoardAdmission {}

        /** The review's event exists for another board, job or admission. Nothing is written. */
        record Mismatched() implements BoardAdmission {}
    }
}
