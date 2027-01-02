package de.tum.cit.aet.hephaestus.ai.usage;

import de.tum.cit.aet.hephaestus.ai.usage.run.model.ReviewCallUsage;
import de.tum.cit.aet.hephaestus.ai.usage.run.model.ReviewCosts;
import de.tum.cit.aet.hephaestus.ai.usage.run.model.RunModelUsage;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * {@link RunModelUsage} from the ledger. Reads join the caller's transaction. The reads of a review's
 * usage and spend open a read-only one when there is none.
 */
@Service
@RequiredArgsConstructor
class RunModelUsageAdapter implements RunModelUsage, ReviewCosts {

    private final LlmUsageEventRepository events;

    @Override
    public @Nullable BigDecimal turnAttemptCost(long workspaceId, UUID turnId, int attempt) {
        return events.sumAttemptCost(workspaceId, UsageSourceType.CONVERSATION_TURN.name(), turnId, attempt);
    }

    @Override
    public List<ReviewCallUsage> reviewUsage(long workspaceId, Set<UUID> reviewIds) {
        if (reviewIds.isEmpty()) return List.of();
        return events.reviewUsage(workspaceId, reviewIds.toArray(UUID[]::new)).stream()
                .map(LlmUsageEventRepository.ReviewUsageRow::usage)
                .toList();
    }

    @Override
    public @Nullable BigDecimal meanReviewCost(long workspaceId, Collection<UUID> reviewIds) {
        if (reviewIds.isEmpty()) return null;
        return events.meanReviewCost(workspaceId, reviewIds.toArray(UUID[]::new));
    }
}
