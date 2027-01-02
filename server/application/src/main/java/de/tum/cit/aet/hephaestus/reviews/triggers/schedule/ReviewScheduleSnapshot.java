package de.tum.cit.aet.hephaestus.reviews.triggers.schedule;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewCadence;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;

record ReviewScheduleSnapshot(String itemKind, ReviewCadence cadence, int lookbackDays, boolean enabled)
        implements ConfigAuditSnapshot {
    static ReviewScheduleSnapshot of(ReviewSchedule s) {
        return new ReviewScheduleSnapshot(s.getKind(), s.getCadence(), s.getLookbackDays(), s.isEnabled());
    }
}
