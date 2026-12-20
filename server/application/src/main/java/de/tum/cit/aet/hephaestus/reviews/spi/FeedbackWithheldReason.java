package de.tum.cit.aet.hephaestus.reviews.spi;

/**
 * Why the seal withheld the feedback of one practice of a review, whatever producer the review has. The practice's
 * results stay observations, and no composition reads them.
 */
public enum FeedbackWithheldReason {
    /**
     * The practice is about a role other than the review's person, such as who merged or an assignee. That role gets no
     * review of its own yet (ADR 0160, amendment of 2026-12-14, item 2).
     */
    ABOUT_ANOTHER_ROLE
}
