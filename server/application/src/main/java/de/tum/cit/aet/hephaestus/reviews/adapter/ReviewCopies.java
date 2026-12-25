package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobOutputs;
import java.util.Collection;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Clears what a review stores beside its results that can quote the reviewed work: the staged content, the output of
 * its jobs with their copy of the work, and the report of a trial. The caller holds the review locks, so no attempt
 * stages again before the caller commits. A job that has not settled keeps its output, and with it why it ended, for
 * its settlement: that of a cancelled review clears both ({@code ReviewJobCompletionService}).
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewCopies {
    private final EndedVersionRepository reviews;
    private final ReviewJobOutputs outputs;

    /** Withholds each staged assignment with {@code reason}, and returns the rows cleared. */
    int clear(long workspaceId, Collection<UUID> reviewIds, String reason) {
        if (reviewIds.isEmpty()) return 0;
        var ids = reviewIds.toArray(UUID[]::new);
        return reviews.clearStagedContent(workspaceId, ids, reason)
                + outputs.clearSettled(workspaceId, reviewIds)
                + reviews.clearTrialReports(workspaceId, ids);
    }
}
