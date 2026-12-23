package de.tum.cit.aet.hephaestus.mentor.spi;

import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The mentor's named admission of feedback for a review that its seal closed (ADR 0160): an item review pinned to the
 * mentor, sealed, and complete or partial. It prepares the package as a running review's is prepared, then the gate,
 * approval and the delivery queue take it, with the copy deadline counted from the seal. The same package returns its
 * receipt; a different package for the same feedback is refused. MANDATORY: it runs in the caller's transaction, which
 * a refusal rolls back.
 */
public interface OnWorkFeedback {
    /** The most drafts that one package may hold. A caller with more submits several packages. */
    int MAX_DRAFTS = 30;

    /**
     * Holds the review as preparation holds it, so a caller can take it before its own rows that preparation follows.
     *
     * @return false when the review is gone
     */
    boolean hold(long workspaceId, UUID reviewId);

    /** Whether a newer review of the review's item, not a trial, has sealed: its feedback speaks for the work now. */
    boolean superseded(long workspaceId, UUID reviewId);

    /** The review's status, read without a lock; empty when the review is gone. */
    Optional<ReviewStatus> status(long workspaceId, UUID reviewId);

    /**
     * Prepares the package.
     *
     * @throws Refused when the review is not a sealed mentor review, a newer review of its item has sealed, the
     *     recipient's processing is suppressed, the feedback already has other content, or a piece is no longer
     *     publishable
     */
    PreparedPackage submit(long workspaceId, UUID reviewId, List<FeedbackDraft> drafts);

    /**
     * Reports that the mentor decided about the review's work, or never will, so that a comment that requested the
     * review gets its answer when nothing is posted. Call it after what the decision submits.
     */
    void decided(long workspaceId, UUID reviewId);

    /** Why a package was refused; the caller's transaction is already marked to roll back. */
    final class Refused extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private final Reason reason;

        public Refused(Reason reason, String detail, Throwable cause) {
            super(detail, cause);
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }

    enum Reason {
        NOT_SEALED,
        /** A newer review of the same item has sealed; its feedback speaks for the work now. */
        SUPERSEDED,
        RECIPIENT_UNAVAILABLE,
        OTHER_CONTENT,
        /** The gate or a changed public history refused a piece, or the review is a scan. */
        NOT_PUBLISHABLE
    }
}
