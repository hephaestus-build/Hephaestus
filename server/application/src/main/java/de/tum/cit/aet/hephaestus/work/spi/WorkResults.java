package de.tum.cit.aet.hephaestus.work.spi;

import java.util.List;
import java.util.Optional;

public interface WorkResults {
    /** Summaries and their results must come from the same admission decision. */
    Optional<Review> forItem(long workspaceId, long accountId, long itemId);

    record Review(ActivityOutcomes.ActivityOutcomeDTO outcome, List<WorkResultDTO> results) {}
}
