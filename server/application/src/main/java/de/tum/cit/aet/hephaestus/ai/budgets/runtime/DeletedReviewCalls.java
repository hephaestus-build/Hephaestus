package de.tum.cit.aet.hephaestus.ai.budgets.runtime;

import de.tum.cit.aet.hephaestus.ai.budgets.LlmUsageRecorder;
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
     * Settles each open call at its upper bound and detaches the receipts. The caller holds the review locks.
     */
    public void settle(long workspaceId, Collection<UUID> reviewIds) {
        usage.settleBeforeDeletion(workspaceId, reviewIds);
    }
}
