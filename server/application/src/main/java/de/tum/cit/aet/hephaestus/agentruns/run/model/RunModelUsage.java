package de.tum.cit.aet.hephaestus.agentruns.run.model;

import de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure;
import java.math.BigDecimal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** What a run's model calls did, as AI Models' ledger recorded them. */
public interface RunModelUsage {
    /** The last model call of the run's attempt that failed; {@code null} when none failed. */
    @Nullable
    ModelCallFailure latestFailure(long workspaceId, UUID runId, int epoch);

    /**
     * What a conversation turn attempt's ended calls cost; {@code null} when it made no call or one of its calls has no
     * price.
     */
    @Nullable
    BigDecimal turnAttemptCost(long workspaceId, UUID turnId, int attempt);
}
