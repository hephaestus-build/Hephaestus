package de.tum.cit.aet.hephaestus.reviews.practices.spi;


/** What a review pinned (ADR 0167 decision 2). */
public enum ReviewVersionKind {
    /** A repository at a commit, with the evidence pinned beside it. A scan reviews one. */
    REPOSITORY_COMMIT,
    /** An immutable version that a team submitted (ADR 0165). */
    SUBMITTED_VERSION,
    /** An item at a revision, such as a pull request, an issue, a conversation thread or a document. */
    ITEM_REVISION;

    /** The kind of version that a review of {@code kind} pins when no submitted version starts it. */
    public static ReviewVersionKind of(ReviewKind kind) {
        return kind == ReviewKind.SCAN ? REPOSITORY_COMMIT : ITEM_REVISION;
    }
}
