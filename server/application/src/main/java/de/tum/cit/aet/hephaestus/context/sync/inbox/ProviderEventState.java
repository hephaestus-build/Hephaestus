package de.tum.cit.aet.hephaestus.context.sync.inbox;

import de.tum.cit.aet.hephaestus.platform.runtime.ContinuingLifecycle;
import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Where one stored event stands. The names are the values of {@code provider_event.state}. */
@ContinuingLifecycle("A replay queues a failed event again, and an arriving event can leave DONE while it is stored.")
public enum ProviderEventState implements Lifecycle<ProviderEventState> {
    /** Waits for its first attempt, a retry, a replay or a new credential. */
    QUEUED,
    /** One server handles it and holds its lease. */
    LEASED,
    /**
     * Its handling ended, and no server handles it again. The deletion of its message also ends it, from every state. An
     * arriving event can start here and move to {@code QUEUED} in the transaction that stores it.
     */
    DONE,
    /** A failed event: Hephaestus stopped trying to handle it, and an admin can replay it. */
    DEAD;

    private static final Map<ProviderEventState, Set<ProviderEventState>> LEGAL = Map.of(
            QUEUED, Set.of(LEASED, DONE),
            LEASED, Set.of(QUEUED, DONE, DEAD),
            DONE, Set.of(QUEUED),
            DEAD, Set.of(QUEUED, DONE));

    @Override
    public boolean canTransitionTo(ProviderEventState next) {
        return Objects.requireNonNull(LEGAL.get(this)).contains(next);
    }
}
