package de.tum.cit.aet.hephaestus.workspaces.settings;

/**
 * A resettable practice-review policy field — naming it in a PATCH clears the override back to
 * inherit.
 */
public enum PracticeReviewField {
    DELIVER_TO_MERGED,
    COOLDOWN_MINUTES,
    /** Clears the branch/repository review scope back to unrestricted. */
    REVIEW_SCOPE,
}
