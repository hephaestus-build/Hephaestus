package de.tum.cit.aet.hephaestus.reviews.job;

/** Why a seal chose its review's producer (ADR 0160): kept on the job beside the producer. */
public enum FeedbackProducerReason {
    /** An earlier seal of the review pinned it, or a server before the pin wrote the review. */
    INHERITED,
    /** Selecting the mentor was off on the server that sealed. No seal records it since the mentor is the default. */
    GATE_CLOSED,
    /** The workspace did not select the mentor. No seal records it now that every workspace takes the mentor. */
    NOT_SELECTED,
    /** A route without a cutover on the server that sealed. No seal records it now: each such review has its own reason. */
    UNSUPPORTED_ROUTE,
    /**
     * No practice is about the review's person, and a practice is about another role that gets no own review yet, such
     * as who merged. The review keeps only its observations, and each such practice records the same reason for its
     * withheld feedback.
     */
    ABOUT_ANOTHER_ROLE,
    /** No practice about the author, or about the reviewer of a pull request review, names a linked person. */
    NO_LINKED_AUTHOR,
    /** Those practices name more than one person. */
    SEVERAL_AUTHORS,
    /** The author's account has not signed in yet. A blocked or deleting author records {@link #OWNER_REFUSED}. */
    AUTHOR_INACTIVE,
    /** The author is no current, visible member of the workspace. */
    AUTHOR_NOT_MEMBER,
    /** The author made no AI choice, or chose No AI. */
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
    /** Team work in an inactive workspace, or an item kind that no producer composes for. */
    TEAM_MENTORING_OFF,
    /** Team work whose review is not for the team's members. */
    NOT_TEAM_AUDIENCE,
    /** Team work whose review nobody requested: the team mentor answers only a request (ADR 0165). */
    NOT_REQUESTED,
    /** The workspace's rule does not permit its team work to reach a model. */
    TEAM_AI_NOT_PERMITTED,
    /** The review's team is not the team of the work, or it is removed, foreign or has no member. */
    NO_CURRENT_TEAM,
    /** The mailbox row for the team is written. */
    TEAM_BOUND,
    /** A scan: an operational review composes nothing (ADR 0167 decision 7). */
    SCAN,
    /** A backfill of a person's work: it records observations and never delivers. */
    BACKFILL,
    /** A review of a file, a repository, a chat thread or a document: such work takes no feedback. */
    NO_FEEDBACK_ROUTE
}
