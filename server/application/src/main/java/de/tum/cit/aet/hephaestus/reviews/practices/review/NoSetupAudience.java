package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.ReviewAudience;

/** The audience of a review that no setup starts (ADR 0167 decision 3). Setups name their own audience. */
public final class NoSetupAudience {
    private NoSetupAudience() {}

    /** A scan or a trial is for admins, and any other review is about a person's work. It is never a team. */
    public static ReviewAudience of(ReviewKind kind, ReviewOrigin origin) {
        return kind == ReviewKind.SCAN || origin == ReviewOrigin.TRIAL
                ? ReviewAudience.OPERATIONAL
                : ReviewAudience.PERSONAL;
    }
}
