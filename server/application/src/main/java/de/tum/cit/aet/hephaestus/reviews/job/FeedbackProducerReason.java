package de.tum.cit.aet.hephaestus.reviews.job;

/** Why a seal chose its review's producer (ADR 0160): kept on the job beside the producer. */
public enum FeedbackProducerReason {
    /** An earlier seal of the review pinned it, or a server before the pin wrote the review. */
    INHERITED,
    /** Selecting the mentor is off on this server. */
    GATE_CLOSED,
    /** The workspace does not select the mentor. */
    NOT_SELECTED,
    /** A practice about someone other than the review's one person, such as who merged: its route ships later. */
    UNSUPPORTED_ROUTE,
    /** No practice about the author, or about the reviewer of a pull request review, names a linked person. */
    NO_LINKED_AUTHOR,
    /** Those practices name more than one person. */
    SEVERAL_AUTHORS,
    /** The author's account has not signed in yet. A blocked or deleting author records {@link #OWNER_REFUSED}. */
    AUTHOR_INACTIVE,
    /** The author is no current, visible member of the workspace. */
    AUTHOR_NOT_MEMBER,
    /** The author chose No AI. Before 2026-12-23 also: the author made no AI choice. */
    AUTHOR_NOT_CONSENTING,
    /** The write fence refused the mailbox row: a processing restriction, or a blocked or deleting author. */
    OWNER_REFUSED,
    /**
     * The review already has a mailbox row for another owner or another admission. A work place's review then has no
     * reference in its inbox, so nothing reaches the work.
     */
    EVENT_MISMATCH,
    /** The mailbox row for the author is written. */
    OWNER_BOUND,
    /** A board in an inactive workspace. */
    WORKSPACE_INACTIVE,
    /** A board review that nobody requested: the mentor answers only a request (ADR 0165). */
    NOT_REQUESTED,
    /** The workspace's rule does not permit its shared work to reach a model. */
    BOARD_REVIEWS_OFF,
    /** The board is gone: the last version of it ended. */
    NO_CURRENT_BOARD,
    /** The mailbox row for the board is written. */
    BOARD_BOUND,
    /** A scan: an operational review composes nothing (ADR 0167 decision 7). */
    SCAN,
    /** A backfill of a person's work: it records observations and never delivers. */
    BACKFILL,
    /** A review of a file, a repository, a chat thread or a document: such work takes no feedback. */
    NO_FEEDBACK_ROUTE
}
