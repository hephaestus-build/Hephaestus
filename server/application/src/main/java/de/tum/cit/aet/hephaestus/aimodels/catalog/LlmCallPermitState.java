package de.tum.cit.aet.hephaestus.aimodels.catalog;

import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * A call permit waits in its pool's queue, holds a grant while its call runs, and closes when the call's transport
 * ends. {@link LlmCallPoolRepository} writes and deletes only waiting permits: an earlier release wrote the other
 * states.
 */
public enum LlmCallPermitState implements Lifecycle<LlmCallPermitState> {
    WAITING,
    ACTIVE,
    CLOSED;

    private static final Map<LlmCallPermitState, Set<LlmCallPermitState>> LEGAL =
            Map.of(WAITING, Set.of(ACTIVE), ACTIVE, Set.of(CLOSED), CLOSED, Set.of());

    @Override
    public boolean canTransitionTo(LlmCallPermitState next) {
        return Objects.requireNonNull(LEGAL.get(this)).contains(next);
    }
}
