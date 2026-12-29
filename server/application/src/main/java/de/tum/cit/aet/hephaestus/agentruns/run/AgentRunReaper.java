package de.tum.cit.aet.hephaestus.agentruns.run;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationObservations;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Takes back the runs whose lease expired, on the database clock, on every server replica at once. Each run is taken
 * back in its own transaction, together with its domain row, by a write that holds only while the lease is still
 * expired: of two replicas, one takes it back and the other changes nothing. One failing run cannot stop the runs
 * behind it. The row also tells every replica when to retry a failed handoff.
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("Takes back expired leases in every workspace; each run carries its workspace")
public class AgentRunReaper {

    private static final Logger log = LoggerFactory.getLogger(AgentRunReaper.class);
    /** The most runs one tick takes back, so a backlog cannot hold a scheduler thread for long. */
    static final int BATCH = 200;

    private @Nullable EvaluationObservations evaluation;

    @Autowired(required = false)
    void observeEvaluation(EvaluationObservations observer) {
        evaluation = observer;
    }

    private final AgentRunRepository runs;
    private final TransactionTemplate transactions;
    private final Map<AgentRunKind, AgentRunHandler> handlers = new EnumMap<>(AgentRunKind.class);
    private final MeterRegistry meters;
    private final AgentRunTiming timing;

    AgentRunReaper(
            AgentRunRepository runs,
            TransactionTemplate transactions,
            List<AgentRunHandler> handlers,
            MeterRegistry meters,
            AgentRunTiming timing) {
        this.runs = runs;
        this.transactions = transactions;
        this.meters = meters;
        this.timing = timing;
        for (AgentRunHandler handler : handlers) {
            if (this.handlers.put(handler.kind(), handler) != null)
                throw new IllegalStateException("Two handlers for runs of kind " + handler.kind());
        }
        // Registered at start, so an alert on a count that is still zero has a series to read.
        meters.counter(AgentMetrics.AGENT_RUN_REAPER_FAILURE);
        for (AgentRunKind kind : AgentRunKind.values()) {
            count(kind, "requeued", 0);
            count(kind, "continued", 0);
            for (AgentRunStopReason reason : List.of(
                    AgentRunStopReason.ATTEMPTS_EXHAUSTED, AgentRunStopReason.NOT_STARTED, AgentRunStopReason.DEADLINE))
                count(kind, reason.name().toLowerCase(Locale.ROOT), 0);
        }
    }

    @Scheduled(
            fixedDelayString = "${hephaestus.agent.capacity.lease-renewal:25s}",
            initialDelayString = "${hephaestus.agent.capacity.lease-renewal:25s}")
    public void reap() {
        try {
            for (AgentRunHandler handler : handlers.values()) {
                String kind = handler.kind().name();
                drain(unwritten -> runs.findExpired(kind, unwritten, timing.read()), row -> takeBack(handler, row));
                drain(
                        unwritten -> runs.findOverdueQueued(kind, unwritten, timing.read()),
                        row -> endOverdue(handler, row));
            }
        } catch (RuntimeException failure) {
            meters.counter(AgentMetrics.AGENT_RUN_REAPER_FAILURE).increment();
            throw failure;
        }
    }

    private void drain(
            IntFunction<Optional<AgentRunRepository.ExpiredRow>> next,
            Consumer<AgentRunRepository.ExpiredRow> takeBack) {
        int unwritten = 0;
        for (int i = 0; i < BATCH; i++) {
            var row = next.apply(unwritten);
            if (row.isEmpty()) return;
            try {
                takeBack.accept(row.get());
            } catch (RuntimeException failure) {
                try {
                    retry(row.get(), failure);
                } catch (RuntimeException writeFailure) {
                    // The row is still at the front. If a peer takes it back, a displaced row waits one tick.
                    unwritten++;
                    writeFailure.addSuppressed(failure);
                    failed(row.get(), writeFailure);
                }
            }
        }
    }

    private void retry(AgentRunRepository.ExpiredRow row, RuntimeException failure) {
        var scheduled = transactions.execute(status -> runs.retryReap(
                row.getId(),
                row.getWorkspaceId(),
                row.getLeaseEpoch(),
                row.getState(),
                row.getReapFailures(),
                timing.read()));
        if (scheduled == null || scheduled.isEmpty()) {
            if (!(failure instanceof StaleRunException)) failed(row, failure);
            return;
        }
        var retry = scheduled.get();
        meters.counter(AgentMetrics.AGENT_RUN_REAPER_FAILURE).increment();
        event(retry.getPersistent() ? log.atError() : log.atWarn(), "agent.run.reaper.failed", row)
                .addKeyValue("run.failed_at", retry.getFailedAt().getEpochSecond())
                .addKeyValue("run.failures", row.getReapFailures() + 1)
                .addKeyValue("run.retry_at", retry.getRetryAt())
                .addKeyValue("error.type", failure.getClass().getName())
                .setCause(failure)
                .log("Run reaper could not take back the run and scheduled another try");
    }

    private void failed(AgentRunRepository.ExpiredRow row, RuntimeException failure) {
        meters.counter(AgentMetrics.AGENT_RUN_REAPER_FAILURE).increment();
        event(log.atWarn(), "agent.run.reaper.failed", row)
                .addKeyValue("error.type", failure.getClass().getName())
                .setCause(failure)
                .log("Run reaper failed without scheduling another try");
    }

    private void takeBack(AgentRunHandler handler, AgentRunRepository.ExpiredRow row) {
        AgentRunKind kind = handler.kind();
        transactions.executeWithoutResult(status -> {
            var run = new AgentRunRef(row.getId(), row.getWorkspaceId());
            handler.lock(run);
            if (handler.cancelInvalidatedRun(run)) return;
            AgentRunFence lost = new AgentRunFence(row.getId(), row.getWorkspaceId(), row.getLeaseEpoch());
            if (row.getPastDeadline()
                    && AgentRunLife.retryLeft(row.getAttempt(), handler.retries())
                    && handler.overdue(lost) instanceof AgentRunHandler.Continued continued) {
                TransactionCallbacks.afterCommit(() -> {
                    count(kind, AgentRunStopReason.DEADLINE.name().toLowerCase(Locale.ROOT));
                    event(log.atInfo(), "agent.run.continued", row)
                            .addKeyValue("run.stop_reason", AgentRunStopReason.DEADLINE.name())
                            .addKeyValue("run.next_id", continued.next().id())
                            .log("Run passed its deadline; its successor continues the work");
                });
                return;
            }
            AgentRunStopReason reason =
                    AgentRunLife.lostClaimEnds(row.getPastDeadline(), row.getAttempt(), handler.retries());
            // The domain moves first, while the run still reads as its lost holder left it.
            if (reason == null) {
                var outcome = handler.lost(lost);
                if (outcome instanceof AgentRunHandler.Continued continued) {
                    TransactionCallbacks.afterCommit(() -> {
                        count(kind, "continued");
                        event(log.atInfo(), "agent.run.continued", row)
                                .addKeyValue("run.next_id", continued.next().id())
                                .log("Run lease expired; its successor continues the work");
                    });
                    return;
                }
                if (outcome instanceof AgentRunHandler.Requeue requeue) {
                    long backoff = handler.retryAfter(row.getAttempt() + 1).toSeconds();
                    if (!taken(
                            status,
                            runs.requeueExpired(
                                    lost.runId(),
                                    lost.workspaceId(),
                                    lost.epoch(),
                                    backoff,
                                    requeue.charge() == AgentRuns.Charge.SPEND ? 1 : 0,
                                    timing.read()))) return;
                    settle(lost);
                    observe(row, EvaluationObservations.RunState.REQUEUED, null);
                    runs.notifyQueued(AgentRunNotifications.CHANNEL, kind.name());
                    count(kind, "requeued");
                    event(log.atInfo(), "agent.run.requeued", row).log("Run lease expired; the run is queued again");
                    return;
                }
                reason = AgentRunStopReason.ATTEMPTS_EXHAUSTED;
            } else {
                handler.ended(lost.run(), lost.epoch(), reason);
            }
            if (!taken(
                    status,
                    runs.endExpired(lost.runId(), lost.workspaceId(), lost.epoch(), reason.name(), timing.read())))
                return;
            settle(lost);
            observe(row, EvaluationObservations.RunState.ENDED, reason);
            count(kind, reason.name().toLowerCase(Locale.ROOT));
            event(log.atInfo(), "agent.run.ended", row)
                    .addKeyValue("run.stop_reason", reason.name())
                    .log(
                            reason == AgentRunStopReason.DEADLINE
                                    ? "Run passed its deadline; the run ended"
                                    : "Run lease expired; the run ended");
        });
    }

    private void endOverdue(AgentRunHandler handler, AgentRunRepository.ExpiredRow row) {
        AgentRunKind kind = handler.kind();
        transactions.executeWithoutResult(status -> {
            var run = new AgentRunRef(row.getId(), row.getWorkspaceId());
            handler.lock(run);
            if (handler.cancelInvalidatedRun(run)) return;
            var reason = AgentRunLife.waitEnds(row.getPastDeadline());
            handler.ended(run, row.getLeaseEpoch(), reason);
            if (!taken(
                    status,
                    runs.endExpired(
                            row.getId(), row.getWorkspaceId(), row.getLeaseEpoch(), reason.name(), timing.read())))
                return;
            observe(row, EvaluationObservations.RunState.ENDED, reason);
            count(kind, reason.name().toLowerCase(Locale.ROOT));
            event(log.atInfo(), "agent.run.ended", row)
                    .addKeyValue("run.stop_reason", reason.name())
                    .log("Queued run passed its time limit and ended");
        });
    }

    private void observe(
            AgentRunRepository.ExpiredRow row,
            EvaluationObservations.RunState state,
            @Nullable AgentRunStopReason reason) {
        if (evaluation != null)
            evaluation.record(new EvaluationObservations.Run(
                    row.getWorkspaceId(), row.getId(), row.getLeaseEpoch(), state, reason));
    }

    /** Settles the model calls that the lost claim left open, in the transaction that takes its run back. */
    private void settle(AgentRunFence lost) {
        int calls = runs.settleOpenCalls(lost.runId(), lost.workspaceId(), lost.epoch());
        if (calls > 0) meters.counter(AgentMetrics.LLM_USAGE_UNVERIFIABLE).increment(calls);
    }

    /** A reaper event names the run as every record of its holder does. */
    private static LoggingEventBuilder event(
            LoggingEventBuilder builder, String name, AgentRunRepository.ExpiredRow row) {
        return builder.addKeyValue("event.name", name)
                .addKeyValue(StructuredLogKeys.RUN_ID, row.getId())
                .addKeyValue(StructuredLogKeys.RUN_EPOCH, row.getLeaseEpoch())
                .addKeyValue(StructuredLogKeys.SUBJECT_KEY, row.getConcurrencyKey())
                .addKeyValue(StructuredLogKeys.WORKSPACE_ID, row.getWorkspaceId())
                .addKeyValue("run.kind", row.getKind());
    }

    /**
     * Whether the run write took the run back. When another replica or a renewal won meanwhile, the domain writes of
     * this transaction are rolled back with it.
     */
    private static boolean taken(TransactionStatus status, int written) {
        if (written == 1) return true;
        status.setRollbackOnly();
        return false;
    }

    private void count(AgentRunKind kind, String outcome) {
        count(kind, outcome, 1);
    }

    private void count(AgentRunKind kind, String outcome, double amount) {
        meters.counter(AgentMetrics.AGENT_RUN_REAPED, "kind", kind.name().toLowerCase(Locale.ROOT), "outcome", outcome)
                .increment(amount);
    }
}
