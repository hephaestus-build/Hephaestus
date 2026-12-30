package de.tum.cit.aet.hephaestus.agentruns.run;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.time.ControlledClock;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.AuthorityGenerations;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The stored runs of the review jobs, conversation turns and personal answers that the sandboxes ran. Nothing
 * claims a run. The rows are read for the run page, and erasure, retention and a workspace purge end and delete them.
 */
@Service
@RequiredArgsConstructor
@NamedInterface(name = "runs", propagate = false)
public class AgentRuns {
    private final AgentRunRepository runs;
    private final MeterRegistry meters;
    private final AuthorityGenerations generations;
    private final Clock clock;

    /** Queues a new run of a subject, with the workspace's authorization generation of now. */
    @Transactional(propagation = Propagation.MANDATORY)
    public AgentRunRef enqueue(
            long workspaceId, AgentRunKind kind, AgentRunBand band, String concurrencyKey, Duration startWithin) {
        return runs.saveAndFlush(new AgentRun(
                        UUID.randomUUID(),
                        workspaceId,
                        kind,
                        band,
                        concurrencyKey,
                        generations.stamp(workspaceId),
                        0,
                        0,
                        runs.databaseClock(),
                        startWithin,
                        Duration.ZERO,
                        null))
                .ref();
    }

    /**
     * Holds the lease until the caller's transaction ends, so no cancel or end can take it meanwhile. Every fenced
     * domain write calls this first.
     *
     * @throws StaleRunException when {@code fence} no longer holds the run
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireCurrent(AgentRunFence fence) {
        if (runs.lockCurrent(fence.runId(), fence.workspaceId(), fence.epoch()).isEmpty())
            throw new StaleRunException();
    }

    /**
     * Ends the run for its holder, and settles the model calls that the claim left open.
     *
     * @return whether the claim held the run, or had already ended it with this reason
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean end(AgentRunFence fence, AgentRunStopReason reason) {
        if (runs.end(fence.runId(), fence.workspaceId(), fence.epoch(), reason.name()) == 1) {
            settled(runs.settleCancelledCalls(List.of(fence.runId()), fence.workspaceId()));
            return true;
        }
        return runs.endedBy(fence.runId(), fence.workspaceId(), fence.epoch(), reason.name());
    }

    /** Moves the open run's deadline to {@code by}, unless it is earlier already. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void endBy(AgentRunRef run, Instant by) {
        runs.endBy(run.id(), run.workspaceId(), by);
    }

    /** The clock that bounds conversation work, including work replayed at a scenario time. */
    public Instant conversationDeadlineClock() {
        Instant replayNow = ControlledClock.replayInstant(clock);
        return replayNow != null ? replayNow : runs.databaseClock();
    }

    /** What the rows of these runs of the workspace say, by run, in one read; locks nothing. */
    @Transactional(readOnly = true)
    public Map<UUID, AgentRunFacts> facts(long workspaceId, Collection<UUID> runIds) {
        if (runIds.isEmpty()) return Map.of();
        return facts(runs.findAllFacts(workspaceId, runIds.toArray(UUID[]::new))).stream()
                .collect(Collectors.toUnmodifiableMap(AgentRunFacts::runId, Function.identity()));
    }

    /**
     * Of these runs, the first {@code count} by the time from which a claim was offered them, and every run that has the
     * same time as the last one. The caller orders the runs of one time and cuts.
     */
    @Transactional(readOnly = true)
    public List<AgentRunFacts> earliestAvailable(long workspaceId, Collection<UUID> runIds, int count) {
        if (runIds.isEmpty()) return List.of();
        return facts(runs.findEarliestAvailable(workspaceId, runIds.toArray(UUID[]::new), count));
    }

    private static List<AgentRunFacts> facts(List<AgentRunRepository.FactsRow> rows) {
        return rows.stream().map(AgentRunRepository.FactsRow::facts).toList();
    }

    /** The workspace's queued runs that wait for {@code hold}. */
    @Transactional(readOnly = true)
    public UUID[] queuedHeld(long workspaceId, AgentRunHold hold) {
        return runs.findQueuedHeld(workspaceId, hold).getIds();
    }

    /**
     * Ends the run and settles the model calls it left open.
     *
     * @return whether the run was still open
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean cancel(AgentRunRef run) {
        return cancel(run.workspaceId(), List.of(run.id())) == 1;
    }

    /**
     * Ends runs in their owners' lock order. Settle them together, after the last run lock. Otherwise a call of a
     * later run can hold that run or its usage row while it waits for the budget of the first settlement.
     *
     * @return the number of runs that were still open
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int cancel(long workspaceId, List<UUID> runIds) {
        List<UUID> cancelled =
                runIds.stream().filter(id -> runs.cancel(id, workspaceId) == 1).toList();
        if (cancelled.isEmpty()) return 0;
        settled(runs.settleCancelledCalls(cancelled, workspaceId));
        return cancelled.size();
    }

    /** Removal has fenced new answers. End the account's existing claims before detaching its calls. */
    @Transactional
    public void cancelPersonalAnswers(long accountId) {
        settled(runs.cancelPersonalAnswers(accountId));
    }

    /** Counts the calls that a run's end settled without a measurement. */
    private void settled(int calls) {
        if (calls > 0) meters.counter(AgentMetrics.LLM_USAGE_UNVERIFIABLE).increment(calls);
    }

    /** Deletes ended runs whose domain rows retention deleted; a run that is not ended stays. */
    @WorkspaceAgnostic("Retention deletes the ended runs of the domain rows it deleted, in every workspace")
    @Transactional(propagation = Propagation.MANDATORY)
    public int retireAll(Collection<UUID> runIds) {
        return runIds.isEmpty() ? 0 : runs.deleteAllEndedById(runIds);
    }

    /**
     * Deletes these runs of the workspace whatever their state, after an erasure deleted the domain rows that pointed
     * to them. Only runs of this workspace match, so a run without a workspace is not deleted here.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int forget(long workspaceId, Collection<UUID> runIds) {
        return runIds.isEmpty() ? 0 : runs.deleteAllInWorkspace(workspaceId, runIds);
    }

    /** Deletes every run of the workspace, after the domain rows that point to them. */
    @Transactional
    public int deleteWorkspace(long workspaceId) {
        return runs.deleteAllByWorkspaceId(workspaceId);
    }
}
