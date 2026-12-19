package de.tum.cit.aet.hephaestus.mentor.conversation.spi;

public enum TeamMessageKind {
    /** A member's own words. */
    MEMBER,
    /** The mentor's feedback that opens the discussion of a review. */
    REVIEW_FEEDBACK,
    /** The mentor's answer to a member's question. */
    ANSWER
}
