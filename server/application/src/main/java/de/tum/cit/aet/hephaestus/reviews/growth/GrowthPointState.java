package de.tum.cit.aet.hephaestus.reviews.growth;

import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The lifecycle of one growth point. The trigger {@code guard_growth_point} refuses every transition that this table
 * does not list, and the CHECKs on {@code growth_point} tie the content to the state.
 */
public enum GrowthPointState implements Lifecycle<GrowthPointState> {
    /** The point holds its outcome and week. */
    ACTIVE,
    /** A result mark withdrew it. It keeps its content, so a restore can bring it back. */
    WITHDRAWN,
    /** The person deleted it. The tombstone keeps only its ids, its practice, its work digest and its origin. */
    DELETED;

    private static final Map<GrowthPointState, Set<GrowthPointState>> LEGAL = Map.of(
            ACTIVE, Set.of(WITHDRAWN, DELETED),
            WITHDRAWN, Set.of(ACTIVE, DELETED),
            DELETED, Set.of());

    @Override
    public boolean canTransitionTo(GrowthPointState next) {
        return Objects.requireNonNull(LEGAL.get(this)).contains(next);
    }
}
