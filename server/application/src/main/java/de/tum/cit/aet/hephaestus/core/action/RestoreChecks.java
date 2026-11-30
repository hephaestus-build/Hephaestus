package de.tum.cit.aet.hephaestus.core.action;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Runs the restore barrier on every server replica, without a leader: it lifts the barrier when nothing is pending,
 * ends each pending action whose kind no provider can prove, and runs the due checks. A check reads its provider only,
 * so a failed or late check changes nothing but its next time.
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("The barrier checks the actions of every workspace; each adapter scopes its own provider read")
public class RestoreChecks {
    private static final Logger log = LoggerFactory.getLogger(RestoreChecks.class);

    /** Checks that one replica runs at the same time. */
    static final int SLOTS = 8;

    /** Longer than any provider read that a check makes. */
    static final Duration LEASE = Duration.ofMinutes(2);

    private final RestoreCheckStore store;
    private final RestoreBarrier barrier;
    private final ObjectMapper mapper;
    private final MeterRegistry meters;
    private final Map<ActionKind, ActionAdapter> adapters = new EnumMap<>(ActionKind.class);
    private final ActionAdmission admission;

    public RestoreChecks(
            RestoreCheckStore store,
            RestoreBarrier barrier,
            ObjectMapper mapper,
            List<ActionAdapter> adapters,
            MeterRegistry meters) {
        this.store = store;
        this.barrier = barrier;
        this.mapper = mapper;
        this.meters = meters;
        for (ActionAdapter adapter : adapters) this.adapters.put(adapter.kind(), adapter);
        admission = ActionAdmission.of(adapters);
    }

    /** Lifts first, so that a run that finds nothing to check still lifts. The next run starts a second later. */
    @Scheduled(fixedDelayString = "PT1S", initialDelayString = "PT10S")
    public void runDue() {
        if (store.lift())
            log.atInfo().addKeyValue("event.name", "restore.barrier.lifted").log("Restore barrier lifted");
        if (!barrier.isUp()) return;
        for (var id : store.findSuppressible(SLOTS * 4))
            store.suppress(id, this::ended).ifPresent(this::recordEnd);
        var claims = store.claim(SLOTS, LEASE, admission);
        if (claims.isEmpty()) return;
        var checks = new ArrayList<Callable<Void>>();
        for (var claim : claims)
            checks.add(() -> {
                run(claim);
                return null;
            });
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            // A check that outlives its lease is cancelled; its late result names a token that moved on.
            threads.invokeAll(checks, LEASE.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException stopping) {
            Thread.currentThread().interrupt();
        }
    }

    void run(RestoreCheckStore.CheckClaim claim) {
        ActionAdapter adapter = Objects.requireNonNull(adapters.get(claim.kind()));
        CheckResult result;
        try {
            result = adapter.check(new ActionCheck(
                    claim.id(),
                    claim.workspaceId(),
                    claim.kind(),
                    claim.idempotencyKey(),
                    mapper.readTree(claim.payload()),
                    claim.readbackRef(),
                    claim.nativeRecipient() == null
                            ? null
                            : mapper.readValue(claim.nativeRecipient(), PersonIdentity.class)));
        } catch (RuntimeException failed) {
            // The class only: a provider's message can quote what it read. Only a complete read proves absence.
            log.atWarn()
                    .addKeyValue("event.name", "restore.check.failed")
                    .addKeyValue("action.id", claim.id())
                    .addKeyValue("action.kind", claim.kind().name())
                    .addKeyValue("error.type", failed.getClass().getName())
                    .log("Restore check failed");
            result = new CheckResult.Unknown();
        }
        store.settle(claim, result, this::ended).ifPresent(this::recordEnd);
    }

    private void ended(ActionEnded ended) {
        Objects.requireNonNull(adapters.get(ended.kind())).ended(ended);
    }

    private void recordEnd(ActionStore.Settled settled) {
        ActionStopReason reason = settled.reason();
        if (reason == null) return;
        Counter.builder(CoreMetrics.ACTION_ENDED)
                .description("Outbox actions that ended, by kind, state and reason")
                .tag("kind", settled.kind().name())
                .tag("state", settled.state().name())
                .tag("reason", reason.name())
                .register(meters)
                .increment();
    }

    /** One minute, then doubling per check, at most 15 minutes. A check spends no attempt of its action. */
    static Duration backoff(int checks) {
        return Duration.ofSeconds(Math.min(900, 60L << Math.min(Math.max(checks, 1) - 1, 4)));
    }
}
