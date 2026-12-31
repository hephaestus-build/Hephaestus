package de.tum.cit.aet.hephaestus.aimodels.runtime;

import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageRecorder;
import java.util.Collection;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The open model calls of reviews that are deleted. It exists also where no runtime is configured. */
@Component
@RequiredArgsConstructor
public class DeletedReviewCalls {
    private final LlmUsageRecorder usage;

    /**
     * Settles each open call at its upper bound, so the budget keeps its charge. The caller holds the locks of the
     * reviews.
     */
    public void settle(long workspaceId, Collection<UUID> reviewIds) {
        usage.settleBeforeDeletion(workspaceId, reviewIds);
    }
}
