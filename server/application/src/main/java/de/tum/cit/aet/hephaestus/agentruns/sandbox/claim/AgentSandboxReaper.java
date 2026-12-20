package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Takes back the sandboxes that no subject needs, on the database clock, on every replica that holds the Kubernetes
 * client. One rule decides it ({@link AgentSandboxRepository#retire}). A ready sandbox whose claim is gone, as after a
 * stopped window deleted the claims, is taken back too, so its subject gets a new sandbox. So is a live sandbox whose
 * claim finished. Then every claim that no row names goes, as after a workspace was deleted, and so do the claims of the
 * taken-back sandboxes. No leader: each statement changes a row once, and each claim call is idempotent.
 */
public class AgentSandboxReaper {

    private static final Logger log = LoggerFactory.getLogger(AgentSandboxReaper.class);

    /** The most sandboxes one tick takes back or deletes, so a backlog cannot hold the scheduler thread for long. */
    static final int BATCH = 100;

    static final List<String> REASONS = List.of("expired", "start_limit", "held", "idle", "lost", "finished", "orphan");

    private final AgentSandboxRepository sandboxes;
    private final AgentSandboxes owner;
    private final SandboxClaims claims;
    private final AgentCapacityProperties capacity;
    private final TransactionTemplate transactions;
    private final MeterRegistry meters;
    private final SandboxCensus census;

    AgentSandboxReaper(
            AgentSandboxRepository sandboxes,
            AgentSandboxes owner,
            SandboxClaims claims,
            AgentCapacityProperties capacity,
            TransactionTemplate transactions,
            MeterRegistry meters) {
        this.sandboxes = sandboxes;
        this.owner = owner;
        this.claims = claims;
        this.capacity = capacity;
        this.transactions = transactions;
        this.meters = meters;
        this.census = new SandboxCensus(meters);
        // Registered at start, so an alert on a count that is still zero has a series to read.
        meters.counter(AgentMetrics.AGENT_SANDBOX_REAPER_FAILURE);
        for (String reason : REASONS) meters.counter(AgentMetrics.AGENT_SANDBOX_REAPED, "reason", reason);
    }

    public void reap() {
        try {
            retire();
            // Read before the claims: a row that was ready then had its claim, so a claim missing from the later list
            // is gone, not still being created.
            var rows = sandboxes.findRows();
            var listed = claims.list();
            census.record(rows, listed);
            var ready = rows.stream()
                    .filter(row -> AgentSandboxState.READY.name().equals(row.getState()))
                    .toList();
            var names = listed.stream().map(SandboxClaims.ListedClaim::name).toList();
            var lost = takeBackLost(ready, names);
            takeBackFinished(listed);
            deleteOrphans(names);
            deleteClaims(lost);
        } catch (RuntimeException e) {
            meters.counter(AgentMetrics.AGENT_SANDBOX_REAPER_FAILURE).increment();
            log.atWarn()
                    .addKeyValue("event.name", "agent.sandbox.reaper.failed")
                    .addKeyValue("error.type", e.getClass().getName())
                    .setCause(e)
                    .log("Sandbox reaper failed; it tries again next tick");
        }
    }

    private void retire() {
        var retired = Objects.requireNonNull(transactions.execute(status -> sandboxes.retire(
                capacity.sandboxStart().toSeconds(),
                capacity.sandboxIdle().toSeconds(),
                capacity.conversationSandboxIdle().toSeconds(),
                BATCH)));
        for (var row : retired) {
            meters.counter(AgentMetrics.AGENT_SANDBOX_REAPED, "reason", row.getReason())
                    .increment();
            SandboxEvents.event(log.atInfo(), "agent.sandbox.taken_back", row)
                    .addKeyValue("sandbox.reason", row.getReason())
                    .log("Sandbox taken back; its claim is deleted next");
        }
    }

    /**
     * Each in a short transaction that takes the row back only while it is still ready with that claim. At most
     * {@link #BATCH} per tick; the rest go on the next one.
     *
     * @return the sandboxes taken back, whose end is {@code deleted}: their claims were gone before the server ended them
     */
    private Set<UUID> takeBackLost(List<AgentSandboxRepository.SandboxRow> ready, List<String> names) {
        var live = new HashSet<>(names);
        var taken = new HashSet<UUID>();
        for (var row : ready) {
            if (taken.size() == BATCH) break;
            if (live.contains(row.getClaimName())) continue;
            var lost = transactions.execute(
                    status -> sandboxes.takeBackLost(row.getId(), row.getWorkspaceId(), row.getClaimName()));
            if (lost == null || lost.isEmpty()) continue;
            taken.add(row.getId());
            meters.counter(AgentMetrics.AGENT_SANDBOX_REAPED, "reason", "lost").increment();
            SandboxEvents.event(log.atInfo(), "agent.sandbox.taken_back", lost.get())
                    .addKeyValue("sandbox.reason", "lost")
                    .log("Ready sandbox without a claim taken back; its subject can start a new one");
        }
        return taken;
    }

    /**
     * A sandbox whose Pod exited, as at a rollout, keeps its claim with {@code Finished=True}. Its row is then neither
     * lost nor idle while its subject's run waits, so it would stay live until its shutdown. Meanwhile the subject gets
     * no new sandbox, and a review's row holds its model pool's starting place, so no review of that pool starts. The
     * finished sandbox never calls the gateway again, so its row goes in either live state. Its claim is deleted next,
     * with the end that its Pod shows. At most {@link #BATCH} per tick.
     */
    private void takeBackFinished(List<SandboxClaims.ListedClaim> listed) {
        var finished = listed.stream()
                .filter(SandboxClaims.ListedClaim::finished)
                .map(SandboxClaims.ListedClaim::name)
                .toList();
        if (finished.isEmpty()) return;
        var taken = Objects.requireNonNull(transactions.execute(status -> sandboxes.takeBackFinished(finished, BATCH)));
        for (var row : taken) {
            meters.counter(AgentMetrics.AGENT_SANDBOX_REAPED, "reason", "finished")
                    .increment();
            SandboxEvents.event(log.atInfo(), "agent.sandbox.taken_back", row)
                    .addKeyValue("sandbox.reason", "finished")
                    .log("Sandbox whose claim finished taken back; its subject can start a new one");
        }
    }

    /** Each claim on its own: one that the API refuses stays for the next tick, and the rest go on. */
    private void deleteClaims(Set<UUID> lost) {
        for (var row : sandboxes.findDeleting(BATCH)) {
            try {
                if (lost.contains(row.getId())) owner.deleteClaim(row, SandboxEnd.deleted());
                else owner.deleteClaim(row);
            } catch (RuntimeException e) {
                meters.counter(AgentMetrics.AGENT_SANDBOX_REAPER_FAILURE).increment();
                SandboxEvents.event(log.atWarn(), "agent.sandbox.claim_delete_failed", row)
                        .addKeyValue("error.type", e.getClass().getName())
                        .log("Could not delete a sandbox's claim; the reaper tries again next tick");
            }
        }
    }

    /**
     * A claim that no row names: its row was deleted with its workspace, or an erasure took the row back while the
     * claim was being created ({@link AgentSandboxes#ensure}). Such a claim's token names no sandbox. A claim is
     * created only after its row commits. The rows are read after {@code names} was listed, so a claim whose row is
     * still being committed is not taken for an orphan.
     */
    private void deleteOrphans(List<String> names) {
        if (names.isEmpty()) return;
        var known = new HashSet<>(sandboxes.findClaimNames(names));
        for (String name : names) {
            if (known.contains(name)) continue;
            try {
                claims.delete(name);
            } catch (RuntimeException e) {
                meters.counter(AgentMetrics.AGENT_SANDBOX_REAPER_FAILURE).increment();
                log.atWarn()
                        .addKeyValue("event.name", "agent.sandbox.claim_delete_failed")
                        .addKeyValue(StructuredLogKeys.SANDBOX_NAME, name)
                        .addKeyValue("error.type", e.getClass().getName())
                        .log("Could not delete a sandbox claim without a row; the reaper tries again next tick");
                continue;
            }
            meters.counter(AgentMetrics.AGENT_SANDBOX_REAPED, "reason", "orphan")
                    .increment();
            log.atInfo()
                    .addKeyValue("event.name", "agent.sandbox.orphan_deleted")
                    .addKeyValue(StructuredLogKeys.SANDBOX_NAME, name)
                    .log("Sandbox claim without a sandbox row deleted");
        }
    }
}
