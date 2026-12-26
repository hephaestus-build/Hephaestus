package de.tum.cit.aet.hephaestus.agentruns.run;

import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * The domain side of one {@link AgentRunKind}. The reaper calls it in the transaction that takes a run back, before it
 * writes the run. The handler may also atomically cancel or continue the run. The domain moves with its run or neither
 * moves, and the domain reads the run as the lost holder left it.
 */
@NamedInterface(name = "runs", propagate = false)
public interface AgentRunHandler {

    AgentRunKind kind();

    /** How many lost leases a run of this kind survives before the reaper ends it. */
    int retries();

    /** How long a run that lost its lease waits before it is offered again, after it spent {@code spentAttempts}. */
    default Duration retryAfter(int spentAttempts) {
        return AgentRuns.backoff(spentAttempts);
    }

    /**
     * Locks the run's domain row, and whatever this kind's writers lock before it. The reaper calls it before anything
     * else, because every writer of a domain row and its run takes the domain row first.
     */
    void lock(AgentRunRef run);

    /**
     * Throws when the caller's transaction does not hold the owner lock of a server run: the lock that {@link #lock}
     * takes. Agent Runs calls it before a domain writer ends, cancels, limits, holds or deletes a server run, so a writer that
     * skipped the owner lock is refused, and Agent Runs never takes an owner lock while it holds a run lock. A kind
     * without server runs keeps the default, which refuses every call.
     *
     * <p>After the removal fence closes admission, {@link AgentRuns#cancelPersonalAnswers} takes only the runs
     * and their calls in its own transaction. It releases both before erasure deletes the Mentor attempts.
     *
     * @throws IllegalStateException when this transaction does not hold the owner lock
     */
    default void requireLocked(AgentRunRef run) {
        throw new IllegalStateException("No owner lock for server run " + run.id());
    }

    /**
     * Cancels both the domain work and its run when a domain stop applies even to a current lease. The reaper calls
     * this under the domain lock. A true result means the handler settled the run and the reaper has no work left.
     */
    default boolean cancelInvalidatedRun(AgentRunRef run) {
        return false;
    }

    /**
     * The lease expired with retries left. The domain either queues the same run, ends, or atomically replaces the run.
     * A continuation already ended the old run and relinked its successor; the reaper must not write it again.
     */
    LossOutcome lost(AgentRunFence fence);

    @NamedInterface(name = "runs", propagate = false)
    sealed interface LossOutcome permits Requeue, End, Continued {}

    @NamedInterface(name = "runs", propagate = false)
    record Requeue() implements LossOutcome {}

    @NamedInterface(name = "runs", propagate = false)
    record End() implements LossOutcome {}

    @NamedInterface(name = "runs", propagate = false)
    record Continued(AgentRunRef next) implements LossOutcome {}

    /**
     * The run's deadline passed with retries left. A kind whose work goes on in another run replaces the run, as
     * {@link #lost} does, and answers {@link Continued}; any other answer ends the run through {@link #ended}.
     */
    default LossOutcome overdue(AgentRunFence fence) {
        return new End();
    }

    /** The run ends without its holder: its leases were lost too often, or its deadline passed. */
    void ended(AgentRunRef run, int lastEpoch, AgentRunStopReason reason);

    /**
     * A recheck refused the run's work, and the run ends with {@link AgentRunStopReason#AUTHORITY_CHANGED}. A kind that
     * records a cause of its own overrides this.
     *
     * @param cause what every reader of the work may learn. Null for a cause that is private to one person, and for a
     *     workspace that is paused or closing
     */
    default void refused(AgentRunRef run, int lastEpoch, ServingAnswer.@Nullable EndReason cause) {
        ended(run, lastEpoch, AgentRunStopReason.AUTHORITY_CHANGED);
    }
}
