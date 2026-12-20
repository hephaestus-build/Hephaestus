package de.tum.cit.aet.hephaestus.aimodels.agent.proxy;

import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelPools;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmCallLimit;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmCallPermitRepository;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmCallPoolProperties;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmCallPoolRepository;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnAgentRuntime;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** {@link RunModelPools} over the pools and the permits that AI Models keeps. */
@Component
@ConditionalOnAgentRuntime
public class LlmCallPools implements RunModelPools {
    private final LlmCallPoolRepository pools;
    private final LlmCallPermitRepository rows;
    private final LlmModelResolver models;
    private final LlmCallPoolProperties properties;
    private final Duration permitAging;

    @Autowired
    LlmCallPools(
            LlmCallPoolRepository pools,
            LlmCallPermitRepository rows,
            LlmModelResolver models,
            LlmCallPoolProperties properties,
            AgentCapacityProperties capacity) {
        this(pools, rows, models, properties, capacity.permitAging());
    }

    LlmCallPools(
            LlmCallPoolRepository pools,
            LlmCallPermitRepository rows,
            LlmModelResolver models,
            LlmCallPoolProperties properties,
            Duration permitAging) {
        this.pools = pools;
        this.rows = rows;
        this.models = models;
        this.properties = properties;
        this.permitAging = permitAging;
    }

    @Override
    public long poolFor(ModelTarget model) {
        return poolFor(new LlmModelResolver.ConnectionRef(
                model.scope(), model.connectionId(), model.modelId(), model.workspaceId()));
    }

    /** {@link #poolFor(ModelTarget)}, for a caller that holds AI Models' own reference. */
    public long poolFor(LlmModelResolver.ConnectionRef ref) {
        Long pool = models.resolveCallPool(ref);
        if (pool == null) throw new IllegalStateException("The configured model is no longer available");
        return pool;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockAdmission(long poolId) {
        if (pools.lockAdmission(poolId).isEmpty())
            throw new IllegalStateException("Configured call pool is unavailable");
    }

    @Override
    public boolean congested(long poolId) {
        return rows.measurementWaitedLong(
                poolId, permitAging.toSeconds(), properties.permitLease().toSeconds());
    }

    @Override
    public String poolLabel(long poolId) {
        return pools.findById(poolId)
                .map(pool -> LlmPoolMeters.label(pool.getSlug()))
                .orElse("unknown");
    }

    @Override
    public Duration admissionSpacing() {
        return permitAging;
    }

    @Override
    public int measurementRoom(int learnedLimit, @Nullable Integer maximum) {
        int limit = LlmCallLimit.effective(learnedLimit, maximum);
        return limit - LlmCallLimit.reserve(limit);
    }
}
