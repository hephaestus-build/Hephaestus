package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.work.spi.ItemKind;

/** How often the runner may review one practice of a work: `pi-review-passes.ts` starts the passes. */
public final class ReviewPasses {
    /** The most passes over one practice of a team's work. */
    public static final int TEAM = 3;

    private ReviewPasses() {}

    /** The most passes over one practice of a work of this kind. */
    public static int most(ItemKind kind) {
        return kind.isTeamWork() ? TEAM : 1;
    }
}
