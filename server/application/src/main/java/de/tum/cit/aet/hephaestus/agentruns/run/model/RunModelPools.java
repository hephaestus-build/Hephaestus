package de.tum.cit.aet.hephaestus.agentruns.run.model;

import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * The call pools that runs share, as the admission of reviews reads them: AI Models owns the pools, their learned limits
 * and their locks. Only a server that runs the agent runtime has them.
 */
public interface RunModelPools {
    /**
     * The model's pool, read from the database now. Every model has one, so only a model that is gone has none, and it
     * answers {@code IllegalStateException}.
     */
    long poolFor(ModelTarget model);

    /**
     * Locks the pool until the caller's transaction ends, so the admissions of reviews to one pool take turns on every
     * server. A caller without a transaction is refused, as is a pool that is gone.
     */
    void lockAdmission(long poolId);

    /** Whether a measuring review's call has waited for the pool longer than the permit aging: the pool is congested. */
    boolean congested(long poolId);

    /** The pool's label on its metrics: its slug, with the pools of workspace models folded into one. */
    String poolLabel(long poolId);

    /** How long a pool must stay uncongested after it admitted a measurement before it admits the next one. */
    Duration admissionSpacing();

    /** The measurement room of the admitted pool when a review prepares its sandbox. */
    int measurementRoom(long poolId);

    /**
     * The calls that measurements may hold in a pool at once: its learned limit, capped by the instance admin's maximum,
     * less the calls kept for interactive work.
     */
    int measurementRoom(int learnedLimit, @Nullable Integer maximum);
}
