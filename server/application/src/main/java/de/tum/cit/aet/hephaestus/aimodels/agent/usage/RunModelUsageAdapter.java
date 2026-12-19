package de.tum.cit.aet.hephaestus.aimodels.agent.usage;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure;
import java.math.BigDecimal;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * {@link RunModelUsage} from the ledger. Reads join the caller's transaction; {@code latestFailure} opens a read-only one
 * when there is none.
 */
@Service
@RequiredArgsConstructor
class RunModelUsageAdapter implements RunModelUsage {

    private final LlmUsageRecorder recorder;
    private final LlmUsageEventRepository events;

    @Override
    public @Nullable ModelCallFailure latestFailure(long workspaceId, UUID runId, int epoch) {
        return recorder.latestFailure(workspaceId, runId, epoch);
    }

    @Override
    public @Nullable BigDecimal turnAttemptCost(long workspaceId, UUID turnId, int attempt) {
        return events.sumAttemptCost(workspaceId, UsageSourceType.CONVERSATION_TURN.name(), turnId, attempt);
    }
}
