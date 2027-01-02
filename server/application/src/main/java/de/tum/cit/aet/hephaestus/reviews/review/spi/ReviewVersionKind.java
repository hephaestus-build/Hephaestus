package de.tum.cit.aet.hephaestus.reviews.review.spi;

/** What a review pinned (ADR 0167 decision 2). */
public enum ReviewVersionKind {
    /** An immutable version of a board that a member sent (ADR 0165). */
    SUBMITTED_VERSION,
    /** An item at a revision, such as a pull request, an issue, a conversation thread or a document. */
    ITEM_REVISION
}
