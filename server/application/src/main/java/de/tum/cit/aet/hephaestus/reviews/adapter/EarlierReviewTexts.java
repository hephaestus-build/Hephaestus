package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobOutputs;
import java.util.Collection;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Clears what a review stores beside its results that can quote the reviewed work: the output and the steps of its
 * earlier jobs, and the report of a trial. The caller holds the review locks.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class EarlierReviewTexts {
    private final EndedVersionRepository reviews;
    private final ReviewJobOutputs outputs;

    /** Returns the rows cleared. */
    int clear(long workspaceId, Collection<UUID> reviewIds) {
        if (reviewIds.isEmpty()) return 0;
        var ids = reviewIds.toArray(UUID[]::new);
        return outputs.clear(workspaceId, reviewIds) + reviews.clearTrialReports(workspaceId, ids);
    }
}
