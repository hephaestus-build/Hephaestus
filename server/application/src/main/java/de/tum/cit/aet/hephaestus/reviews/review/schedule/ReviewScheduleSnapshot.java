package de.tum.cit.aet.hephaestus.reviews.review.schedule;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewCadence;

record ReviewScheduleSnapshot(
        String itemKind,
        ReviewCadence cadence,
        int lookbackDays,
        boolean enabled)
        implements ConfigAuditSnapshot {
    static ReviewScheduleSnapshot of(ReviewSchedule s) {
        return new ReviewScheduleSnapshot(
                s.getKind(), s.getCadence(), s.getLookbackDays(), s.isEnabled());
    }
}
