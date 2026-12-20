package de.tum.cit.aet.hephaestus.workspaces.practices.review.setup;

import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditSnapshot;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The review setup that a team project is offered, on the team's audit trail. It names no person. Both are null while
 * the team has none.
 */
record TeamReviewSetupAuditSnapshot(
        @Nullable UUID reviewSetupId, @Nullable List<Long> practiceIds) implements ConfigAuditSnapshot {
    static final TeamReviewSetupAuditSnapshot NONE = new TeamReviewSetupAuditSnapshot(null, null);
}
