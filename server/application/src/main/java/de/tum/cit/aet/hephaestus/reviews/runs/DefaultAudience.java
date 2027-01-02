package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;

/** The audience of a review whose request names none (ADR 0167 decision 3). */
public final class DefaultAudience {
    private DefaultAudience() {}

    /** A trial is for admins, and any other review is about a person's work. */
    public static ReviewAudience of(ReviewKind kind) {
        return kind == ReviewKind.TRIAL ? ReviewAudience.OPERATIONAL : ReviewAudience.PERSONAL;
    }
}
