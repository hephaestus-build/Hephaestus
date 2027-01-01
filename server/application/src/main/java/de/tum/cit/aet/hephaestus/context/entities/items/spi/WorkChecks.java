package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.List;
import java.util.Optional;

public interface WorkChecks {
    /** Summaries and their checks must come from the same admission decision. */
    Optional<Review> forItem(long workspaceId, long accountId, long itemId);

    record Review(ActivityOutcomes.ActivityOutcomeDTO outcome, List<WorkCheckDTO> checks) {}
}
