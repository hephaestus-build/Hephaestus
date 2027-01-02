package de.tum.cit.aet.hephaestus.context.actions.outbox;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Each replica ends pending actions that no provider can prove and runs the due checks. A check only reads its
 * provider, so a failed or late check changes only its next time. An instance admin lifts the hold.
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("The barrier claims actions across workspaces and checks each in its stored workspace")
public class RestoreChecks {
    private static final Logger log = LoggerFactory.getLogger(RestoreChecks.class);

    /** Checks that one replica runs at the same time. */
    static final int SLOTS = 8;

    /** The unprovable reason of a check whose adapter cannot record the data that its read returned. */
    static final String FOLLOW_UP_UNSUPPORTED = "follow-up-unsupported";

    /** The unprovable reason of a check that an instance admin stopped. */
    static final String STOPPED = "checks-stopped";

    /** Longer than any provider read that a check makes. */
    static final Duration LEASE = Duration.ofMinutes(10);

    /** Checks of one organization that one request ends. Each takes a transaction, and the admin waits for the answer. */
    public static final int STOP_BATCH = 500;

    private final OrganizationJobs organizations;
    private final RestoreCheckStore store;
    private final ObjectMapper mapper;
    private final MeterRegistry meters;
    private final Map<ActionKind, ActionAdapter> adapters = new HashMap<>();
    private final ActionOwners owners;
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    @Autowired
    public RestoreChecks(
            OrganizationJobs organizations,
            RestoreCheckStore store,
            ObjectMapper mapper,
            ActionKinds kinds,
            MeterRegistry meters) {
        this(organizations, store, mapper, List.copyOf(kinds.adapters()), meters);
    }

    RestoreChecks(
            OrganizationJobs organizations,
            RestoreCheckStore store,
            ObjectMapper mapper,
            List<ActionAdapter> adapters,
            MeterRegistry meters) {
        this.organizations = organizations;
        this.store = store;
        this.mapper = mapper;
        this.meters = meters;
        for (ActionAdapter adapter : adapters) this.adapters.put(adapter.kind(), adapter);
        owners = new AdapterOwners(this.adapters);
    }

    /**
     * Checks also run after confirmation for actions that enter the outbox pending. The hold covers the installation, so
     * a pending check of a suspended organization would keep it in place for every other one.
     */
    @OrganizationJob(OrganizationJob.Scope.INCLUDING_SUSPENDED)
    @Scheduled(fixedDelayString = "PT1S", initialDelayString = "PT10S")
    public void runDue() {
        for (var id : store.findSuppressible(SLOTS * 4)) {
            try {
                store.suppress(id, owners).ifPresent(this::recordEnd);
            } catch (RuntimeException failed) {
                // The action stays pending and is ended on the next run; the others go on.
                recordFailed(id, "suppress", failed);
            }
        }
        var claims = store.claim(SLOTS, LEASE);
        if (claims.isEmpty()) return;
        var checks = new ArrayList<Callable<Void>>();
        for (var claim : claims)
            checks.add(OrganizationJobs.captureCall(() -> {
                run(claim);
                return null;
            }));
        try {
            // A check that outlives its lease is cancelled, and this run does not wait for it to stop: a provider read
            // can ignore the interrupt. Its late result names a token that moved on, so it records nothing.
            threads.invokeAll(checks, LEASE.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException stopping) {
            Thread.currentThread().interrupt();
        }
    }

    /** Holds live sends again from now. A request without a lift names a barrier that is still up. */
    public Optional<RestoreBarrier.Raised> hold(
            Instant heldSince, @Nullable Instant liftedAt, Consumer<RestoreBarrier.Raised> audit) {
        if (liftedAt == null) return Optional.empty();
        try {
            var raised = store.hold(heldSince, liftedAt, audit);
            log.atInfo()
                    .addKeyValue("event.name", "restore.hold.raised")
                    .addKeyValue("restore.held_since", raised.heldSince().toString())
                    .addKeyValue("restore.marked", raised.marked())
                    .log("Restore hold raised");
            return Optional.of(raised);
        } catch (RestoreCheckStore.BarrierChanged changed) {
            return Optional.empty();
        }
    }

    /** The checks of each organization that one stop ends, of the barrier raised at {@code heldSince}. */
    public record StopPlan(Instant heldSince, Map<Long, List<UUID>> checksByOrganization) {
        public int checks() {
            return checksByOrganization.values().stream().mapToInt(List::size).sum();
        }
    }

    /** What {@link #stop(StopPlan)} ended, and the actions of the whole installation that still wait for their check. */
    public record Stopped(int stopped, long stillPending) {}

    /** The checks to stop, or empty when the barrier raised at {@code heldSince} is lifted or was raised again. */
    public Optional<StopPlan> planStop(Instant heldSince) {
        if (!store.holds(heldSince)) return Optional.empty();
        var checks = new HashMap<Long, List<UUID>>();
        organizations
                .inEveryOrganization(() ->
                        Map.entry(OrganizationJobs.requireCurrent().id(), store.findStoppable(heldSince, STOP_BATCH)))
                .forEach(found -> checks.put(found.getKey(), found.getValue()));
        return Optional.of(new StopPlan(heldSince, checks));
    }

    /**
     * Ends planned checks as unproven and leaves the hold in place. An action under a live attempt lease stays
     * pending. If the hold changes, the stop ends no further check. A second stop continues where this one ended.
     */
    public Stopped stop(StopPlan plan) {
        var results = organizations.inEveryOrganization(() -> stopHere(
                plan.heldSince(),
                plan.checksByOrganization()
                        .getOrDefault(OrganizationJobs.requireCurrent().id(), List.of())));
        var all = new Stopped(
                results.stream().mapToInt(Stopped::stopped).sum(),
                results.stream().mapToLong(Stopped::stillPending).sum());
        (all.stopped() > 0 ? log.atWarn() : log.atInfo())
                .addKeyValue("event.name", "restore.checks.stopped")
                .addKeyValue("restore.stopped", all.stopped())
                .addKeyValue("restore.pending", all.stillPending())
                .log("Restore checks stopped");
        return all;
    }

    private Stopped stopHere(Instant heldSince, List<UUID> checks) {
        int stopped = 0;
        for (var id : checks) {
            try {
                var settled = store.stop(id, heldSince, owners);
                settled.ifPresent(this::recordEnd);
                if (settled.isPresent()) stopped++;
            } catch (RestoreCheckStore.BarrierChanged changed) {
                break;
            } catch (RuntimeException failed) {
                // The action stays pending, and the caller sees it in the count.
                recordFailed(id, "stop", failed);
            }
        }
        return new Stopped(stopped, store.countPending(heldSince));
    }

    /** A later restore or a pending check invalidates confirmation. */
    public boolean confirm(Instant heldSince, Runnable audit) {
        if (!store.confirm(heldSince, audit)) return false;
        log.atInfo().addKeyValue("event.name", "restore.barrier.lifted").log("Restore barrier lifted");
        return true;
    }

    void run(RestoreCheckStore.CheckClaim claim) {
        Long workspace = claim.workspaceId();
        if (workspace == null) OrganizationJobs.noWorkspace().run(() -> check(claim));
        else OrganizationJobs.workspace(workspace).run(() -> check(claim));
    }

    private void check(RestoreCheckStore.CheckClaim claim) {
        ActionAdapter adapter = Objects.requireNonNull(adapters.get(claim.kind()));
        CheckResult.Decision decision;
        Runnable followUp = () -> {};
        try {
            var check = new ActionCheck(
                    claim.id(),
                    claim.workspaceId(),
                    claim.kind(),
                    claim.idempotencyKey(),
                    claim.deliveryKey(),
                    ActionCheck.decode(() -> mapper.readTree(claim.payload())),
                    claim.readbackRef(),
                    claim.nativeRecipient() == null
                            ? null
                            : ActionCheck.decode(() -> mapper.readValue(claim.nativeRecipient(), PersonIdentity.class)),
                    claim.barrierHeldSince(),
                    claim.mayHaveWritten());
            switch (adapter.check(check)) {
                case CheckResult.Decision checked -> decision = checked;
                case CheckResult.WithFollowUp checked -> {
                    if (adapter instanceof RestoreFollowUp applier) {
                        decision = checked.decision();
                        followUp = () -> applier.apply(check, checked.data());
                    } else {
                        // A check that cannot record what it read would repeat for ever; it ends unproven instead.
                        log.atError()
                                .addKeyValue("event.name", "restore.check.follow_up_unsupported")
                                .addKeyValue("action.id", claim.id())
                                .addKeyValue("action.kind", claim.kind().name())
                                .log("Restore check returned data that its adapter cannot record");
                        decision = new CheckResult.Unprovable(FOLLOW_UP_UNSUPPORTED);
                    }
                }
            }
            // A provider that could not answer holds the barrier as a failure does, so the operator sees each one.
            if (decision instanceof CheckResult.Unknown)
                log.atWarn()
                        .addKeyValue("event.name", "restore.check.unknown")
                        .addKeyValue("action.id", claim.id())
                        .addKeyValue("action.kind", claim.kind().name())
                        .log("Restore check proved nothing");
        } catch (ActionCheck.UnreadableContent unreadable) {
            decision = new CheckResult.Unprovable(CheckResult.UNREADABLE_CONTENT);
        } catch (RuntimeException failed) {
            // The class only: a provider's message can quote what it read. Only a complete read proves absence.
            log.atWarn()
                    .addKeyValue("event.name", "restore.check.failed")
                    .addKeyValue("action.id", claim.id())
                    .addKeyValue("action.kind", claim.kind().name())
                    .addKeyValue("error.type", failed.getClass().getName())
                    .log("Restore check failed");
            decision = new CheckResult.Unknown();
        }
        try {
            store.settle(claim, decision, followUp, owners).ifPresent(this::recordEnd);
        } catch (RuntimeException failed) {
            // Nothing recorded: the check lease runs out, and the action is checked again.
            recordFailed(claim.id(), "check", failed);
        }
    }

    private void recordFailed(UUID id, String step, RuntimeException failed) {
        log.atWarn()
                .addKeyValue("event.name", "action.record.failed")
                .addKeyValue("action.id", id)
                .addKeyValue("action.step", step)
                .addKeyValue("error.type", failed.getClass().getName())
                .log("Restore check result could not be recorded");
        Counter.builder(CoreMetrics.ACTION_RECORD_FAILED)
                .description("Outbox results and ends that could not be recorded, by step")
                .tag("step", step)
                .register(meters)
                .increment();
    }

    @PreDestroy
    void stop() {
        threads.shutdownNow();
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
        if (settled.state() == ActionState.UNCERTAIN)
            log.atWarn()
                    .addKeyValue("event.name", "action.ended.uncertain")
                    .addKeyValue("action.id", settled.id())
                    .addKeyValue("action.kind", settled.kind().name())
                    .addKeyValue("action.reason", reason.name())
                    .log("Action ended uncertain");
    }

    /** One minute, then doubling per check, at most 15 minutes. A check spends no attempt of its action. */
    static Duration backoff(int checks) {
        return Duration.ofSeconds(Math.min(900, 60L << Math.min(Math.max(checks, 1) - 1, 4)));
    }
}
