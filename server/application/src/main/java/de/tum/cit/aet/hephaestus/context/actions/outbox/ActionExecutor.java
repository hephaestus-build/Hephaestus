package de.tum.cit.aet.hephaestus.context.actions.outbox;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationObservations;
import de.tum.cit.aet.hephaestus.platform.web.errors.MaintenanceInProgressException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.SmartLifecycle;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Carries out the outbox on every server replica, without a leader: replicas share the rows through
 * {@code SKIP LOCKED} claims and leases on the database clock. A crashed replica's lease expires, and another replica
 * takes the action again, or ends it {@link ActionState#UNCERTAIN} when its kind cannot read back.
 *
 * <p>Each replica runs up to {@link #SLOTS} attempts at once, and each run claims only into free slots, so one slow
 * attempt never holds back the others. Spring's graceful shutdown waits for the attempts in flight
 * ({@link SmartLifecycle}).
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("The executor runs every workspace's actions; each adapter scopes its own provider call")
public class ActionExecutor implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(ActionExecutor.class);

    /** Longer than any provider call an adapter makes, with {@link #WRITE_MARGIN} to spare. */
    public static final Duration LEASE = Duration.ofMinutes(2);

    /**
     * A write starts only while this much of the lease is left. An adapter's provider call must end within it, or a
     * reclaim may overlap the call; an at-most-once kind is never reclaimed after its write started.
     */
    static final Duration WRITE_MARGIN = Duration.ofSeconds(60);

    /**
     * How long an ended action stays, except Slack outcomes kept with their conversation. Longer than any notice's
     * own expiry, so a late redelivery still finds its idempotency key.
     */
    static final Duration RETENTION = Duration.ofDays(30);

    /** The failed ends that {@code HephaestusOutboxFailing} counts. A recipient or target that the server finds missing is a normal end. */
    private static final List<ActionStopReason> FAILURES_TO_FIX =
            List.of(ActionStopReason.REJECTED, ActionStopReason.NOT_CONFIGURED, ActionStopReason.ATTEMPTS_EXHAUSTED);

    /** How long an action waits before it asks again whether its workspace was resumed. */
    static final Duration UNTIL_RESUME = Duration.ofMinutes(5);

    /** A person can wait for the answer of a {@link #runWaiting}. */
    static final Duration WAITING_RUN = Duration.ofSeconds(30);

    /** Actions one replica claims and runs at the same time. */
    static final int SLOTS = 16;

    private @Nullable EvaluationObservations evaluation;

    @Autowired(required = false)
    void observeEvaluation(EvaluationObservations observer) {
        evaluation = observer;
    }

    private final ActionStore store;
    private final ObjectMapper mapper;
    private final Workspaces workspaces;
    private final Map<ActionKind, ActionAdapter> adapters = new HashMap<>();
    private final MeterRegistry meters;
    private final ActionOwners owners;
    private final Duration lease;

    /** One permit per attempt in flight; an attempt returns it when it ends or its lease runs out. */
    private final Semaphore slots = new Semaphore(SLOTS);

    private final ExecutorService attempts = Executors.newVirtualThreadPerTaskExecutor();
    /** The attempts in flight, each under its own key: a lost lease can run the same action twice at once. */
    private final Map<UUID, CompletableFuture<ActionResult>> inFlight = new ConcurrentHashMap<>();

    private volatile boolean running = true;

    @Autowired
    public ActionExecutor(
            ActionStore store, ObjectMapper mapper, Workspaces workspaces, ActionKinds kinds, MeterRegistry meters) {
        this(store, mapper, workspaces, List.copyOf(kinds.adapters()), meters, LEASE);
    }

    ActionExecutor(
            ActionStore store,
            ObjectMapper mapper,
            Workspaces workspaces,
            List<ActionAdapter> adapters,
            MeterRegistry meters) {
        this(store, mapper, workspaces, adapters, meters, LEASE);
    }

    /** @param lease how long a claim holds its action, and so the longest an attempt holds its slot */
    ActionExecutor(
            ActionStore store,
            ObjectMapper mapper,
            Workspaces workspaces,
            List<ActionAdapter> adapters,
            MeterRegistry meters,
            Duration lease) {
        this.lease = lease;
        this.store = store;
        this.mapper = mapper;
        this.workspaces = workspaces;
        this.meters = meters;
        for (ActionAdapter adapter : adapters)
            if (this.adapters.put(adapter.kind(), adapter) != null)
                throw new IllegalStateException("Two adapters carry out " + adapter.kind());
        owners = new AdapterOwners(this.adapters);
        // Alerts read a failed end, an uncertain end and a failed record. A counter that first appears at 1 shows no
        // increase to Prometheus, so each of these series exists at 0 from the start.
        for (ActionKind kind : this.adapters.keySet()) {
            for (ActionStopReason reason : ActionStopReason.values()) {
                if (reason.outcomeUnknown()) endCounter(meters, kind, ActionState.UNCERTAIN, reason);
            }
            for (ActionStopReason reason : FAILURES_TO_FIX) endCounter(meters, kind, ActionState.FAILED, reason);
        }
        recordFailures("end");
        recordFailures("settle");
    }

    /** Ends what can no longer run, then starts due actions in the free slots. The next run starts a second later. */
    @OrganizationJob
    @Scheduled(fixedDelayString = "PT1S", initialDelayString = "PT10S")
    public void runDue() {
        startDue();
    }

    /** Retention visits every workspace. A send must not wait for that pass. */
    @OrganizationJob(OrganizationJob.Scope.INCLUDING_SUSPENDED)
    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT5M")
    @SchedulerLock(name = "action-retention", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void deleteEnded() {
        store.deleteEnded(RETENTION);
    }

    /** {@link #runDue}, returning the attempts it started. */
    List<CompletableFuture<ActionResult>> startDue() {
        if (!running) return List.of();
        for (UUID id : store.findStale(SLOTS * 4)) {
            try {
                store.endStale(id, owners).ifPresent(end -> recordEnd(meters, end));
            } catch (RuntimeException failed) {
                // The action stays stale and is ended again on the next run; the others go on.
                log.atWarn()
                        .addKeyValue("event.name", "action.record.failed")
                        .addKeyValue("action.id", id)
                        .addKeyValue("action.step", "end")
                        .addKeyValue("error.type", failed.getClass().getName())
                        .log("Stale action could not end");
                recordFailure("end");
            }
        }
        int free = slots.drainPermits();
        if (free == 0) return List.of();
        List<ActionStore.Claim> claims;
        try {
            claims = store.claim(free, lease);
        } catch (RuntimeException failed) {
            slots.release(free);
            throw failed;
        }
        // Each claim keeps one of the permits taken; a claim that does not start returns its own.
        slots.release(free - claims.size());
        var started = new ArrayList<CompletableFuture<ActionResult>>();
        try {
            for (ActionStore.Claim claim : claims) started.add(launch(claim));
        } finally {
            slots.release(claims.size() - started.size());
        }
        return started;
    }

    /**
     * Runs a claim on its own thread. Its slot is free again when the attempt ends or its lease runs out, whichever
     * comes first: a provider that holds a call open past the lease keeps its thread but not its slot, because the
     * reaper ends its action and its late result names a lease that has moved on, so it records nothing.
     */
    private CompletableFuture<ActionResult> launch(ActionStore.Claim claim) {
        CompletableFuture<ActionResult> attempt;
        try {
            attempt = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(() -> run(claim)), attempts)
                    .orTimeout(lease.toMillis(), TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException stopping) {
            // The replica stops: the lease runs out, and another replica takes the action again.
            slots.release();
            return CompletableFuture.failedFuture(stopping);
        }
        UUID key = UUID.randomUUID();
        inFlight.put(key, attempt);
        return attempt.whenComplete((result, failure) -> {
            slots.release();
            inFlight.remove(key);
            if (failure instanceof TimeoutException)
                event(log.atWarn(), "action.attempt.outlived", claim.id(), claim.workspaceId(), claim.kind())
                        .log("Outbox attempt outlived its lease and keeps running");
            else if (failure != null)
                // The classes only, as for an adapter's failure; the lease recovers the action.
                event(log.atWarn(), "action.attempt.failed", claim.id(), claim.workspaceId(), claim.kind())
                        .addKeyValue("action.attempt", claim.attempts())
                        .addKeyValue(
                                "error.type",
                                (failure instanceof CompletionException wrapped && wrapped.getCause() != null
                                                ? wrapped.getCause()
                                                : failure)
                                        .getClass()
                                        .getName())
                        .addKeyValue(
                                "error.root_type",
                                NestedExceptionUtils.getMostSpecificCause(failure)
                                        .getClass()
                                        .getName())
                        .log("Action attempt failed");
        });
    }

    /**
     * Waits for the attempts in flight to end, at most {@code timeout}.
     *
     * @return whether none is left
     */
    public boolean awaitIdle(Duration timeout) {
        long end = System.nanoTime() + timeout.toNanos();
        while (!inFlight.isEmpty()) {
            long left = end - System.nanoTime();
            if (left <= 0) return false;
            try {
                CompletableFuture.allOf(inFlight.values().toArray(new CompletableFuture<?>[0]))
                        .get(left, TimeUnit.NANOSECONDS);
            } catch (TimeoutException late) {
                return false;
            } catch (ExecutionException failed) {
                // Each attempt records its own failure; waiting goes on for the others.
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    /** Claims again after a {@link #stop}: a test context that Spring paused and resumed, for example. */
    @Override
    public void start() {
        running = true;
    }

    /** Claims nothing more and waits for the attempts in flight. */
    @Override
    public void stop() {
        running = false;
        awaitIdle(lease);
    }

    /**
     * Spring waits for the callback at most one shutdown phase ({@code spring.lifecycle.timeout-per-shutdown-phase});
     * an attempt cut after that is recovered by its lease.
     */
    @Override
    public void stop(Runnable callback) {
        running = false;
        Thread.ofVirtual().start(() -> {
            awaitIdle(lease);
            callback.run();
        });
    }

    /** The attempt threads end with the bean, after the lifecycle stopped claiming. */
    @PreDestroy
    void close() {
        attempts.shutdown();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /**
     * Adds the action already claimed and carries it out on the caller's thread, for a caller that shows the result
     * at once. Empty when its idempotency key was already enqueued.
     *
     * @throws MaintenanceInProgressException while a database migration runs ({@link ActionStore#start})
     */
    public Optional<ActionResult> runNow(ActionRequest request) {
        return store.start(request, LEASE).map(this::run);
    }

    /** Carries out an admitted lane head now with its registered adapter. */
    public Optional<ActionResult> runNow(UUID id) {
        return store.claim(id, LEASE).map(this::run);
    }

    /**
     * Gives each waiting action of these owners one attempt now. In a workspace that is not active, such an attempt reads
     * a started write back and starts none. It stops after {@link #WAITING_RUN}, and the rest waits as before.
     */
    public void runWaiting(long workspaceId, Collection<String> keyPrefixes) {
        long end = System.nanoTime() + WAITING_RUN.toNanos();
        for (UUID id : store.waiting(workspaceId, keyPrefixes)) {
            if (System.nanoTime() - end >= 0) return;
            store.claimNow(workspaceId, id, LEASE).ifPresent(this::run);
        }
    }

    ActionResult run(ActionStore.Claim claim) {
        return run(claim, Objects.requireNonNull(adapters.get(claim.kind())));
    }

    /**
     * Carries out a claim with the given adapter. The log context supplies the action, its attempt and its workspace
     * for the duration of the attempt. The caller's context is back when it returns: {@link
     * #runNow} runs on a request thread. The keys are the observability contract's names, written here because {@code
     * core} cannot depend on the observability module.
     */
    @SuppressWarnings("try") // The scope follows the attempt through its provider call and commit.
    ActionResult run(ActionStore.Claim claim, ActionAdapter adapter) {
        Map<String, String> caller = MDC.getCopyOfContextMap();
        MDC.put("action.id", claim.id().toString());
        MDC.put("action.kind", claim.kind().name());
        MDC.put("action.attempt", Integer.toString(claim.attempts()));
        if (claim.workspaceId() == null) MDC.remove("workspace.id");
        else MDC.put("workspace.id", claim.workspaceId().toString());
        try (var evaluationCall = evaluation == null
                ? null
                : evaluation.beginCall(
                        EvaluationObservations.CallKind.OUTBOX, claim.id().toString())) {
            Long workspace = claim.workspaceId();
            return workspace == null
                    ? OrganizationJobs.noWorkspace().call(() -> attempt(claim, adapter))
                    : OrganizationJobs.workspace(workspace).call(() -> attempt(claim, adapter));
        } finally {
            if (caller == null) MDC.clear();
            else MDC.setContextMap(caller);
        }
    }

    private ActionResult attempt(ActionStore.Claim claim, ActionAdapter adapter) {
        var fenced = new AtomicBoolean();
        var withdrawn = new AtomicReference<@Nullable ActionStopReason>();
        var refusal = new AtomicReference<@Nullable ActionResult>();
        var payload = mapper.readTree(claim.payload());
        var attempt = new ActionAttempt(
                claim.id(),
                claim.workspaceId(),
                claim.kind(),
                claim.idempotencyKey(),
                claim.deliveryKey(),
                payload,
                claim.attempts(),
                claim.epoch(),
                claim.writeStarted(),
                MessageRule.begin(claim.writeStarted(), claim.seen()) instanceof MessageRule.Step.LookFirst,
                claim.readbackRef(),
                additionalProof -> {
                    try {
                        boolean begun = store.beginWrite(
                                claim,
                                WRITE_MARGIN,
                                () -> {
                                    boolean started = claim.writeStarted() || fenced.get();
                                    withdrawn.set(
                                            adapter.sourceIsCurrent(claim.workspaceId(), payload, started)
                                                    ? adapter.switchedOff(claim.workspaceId(), payload, started)
                                                    : ActionStopReason.WITHDRAWN);
                                    return withdrawn.get() == null;
                                },
                                () -> {
                                    refusal.set(stopped(claim, adapter, payload, false));
                                    return refusal.get() == null && additionalProof.getAsBoolean();
                                });
                        if (begun) fenced.set(true);
                        return begun;
                    } catch (ActionStore.SourceWithdrawn refused) {
                        // The content owner can also have taken it back.
                        withdrawn.compareAndSet(null, ActionStopReason.WITHDRAWN);
                        return false;
                    }
                },
                claim.nativeRecipient() == null
                        ? null
                        : mapper.readValue(claim.nativeRecipient(), PersonIdentity.class));
        ActionResult result;
        try {
            var stopped = stopped(claim, adapter, payload, claim.writeStarted());
            result = stopped != null ? stopped : adapter.execute(attempt);
        } catch (RuntimeException failure) {
            // The classes only: a provider's exception message can carry the payload it refused.
            event(log.atWarn(), "action.attempt.failed", claim.id(), claim.workspaceId(), claim.kind())
                    .addKeyValue("action.attempt", claim.attempts())
                    .addKeyValue("error.type", failure.getClass().getName())
                    .addKeyValue(
                            "error.root_type",
                            NestedExceptionUtils.getMostSpecificCause(failure)
                                    .getClass()
                                    .getName())
                    .log("Action attempt failed");
            var limit = limitOf(failure);
            result = MessageRule.brokeOff(
                    claim.kind(),
                    fenced.get() || claim.writeStarted(),
                    backoff(claim.attempts()),
                    limit == null ? null : untilEndOf(limit));
        }
        // The workspace or its tool stopped during the attempt: the fence refused, or the provider could not be reached
        // any more. What the fence saw counts, because the stop can have ended since.
        boolean unread = result instanceof ActionResult.Reread;
        if (unread || !fenced.get()) {
            var stopped = unread ? null : refusal.get();
            if (stopped == null && (unread || (!claim.writeStarted() && reachedNobody(result))))
                stopped = stopped(claim, adapter, payload, unread);
            if (stopped != null) result = stopped;
        }
        // The adapter sees only a refused fence, whatever it returns for that.
        var reason = withdrawn.get();
        if (reason != null) result = new ActionResult.Cancelled(reason);
        if (evaluation != null) {
            String providerObjectId = result instanceof ActionResult.Done done ? done.providerObjectId() : null;
            evaluation.record(new EvaluationObservations.DeliveryAttempt(
                    claim.id(), claim.workspaceId(), claim.attempts(), providerObjectId));
        }
        Optional<ActionStore.Settled> settled;
        try {
            settled = store.settle(claim, result, owners);
        } catch (RuntimeException failed) {
            // Nothing recorded: the lease runs out, and the next attempt reads back or ends the action.
            event(log.atWarn(), "action.record.failed", claim.id(), claim.workspaceId(), claim.kind())
                    .addKeyValue("action.step", "settle")
                    .addKeyValue("error.type", failed.getClass().getName())
                    .log("Action result could not be recorded");
            recordFailure("settle");
            settled = Optional.empty();
        }
        if (settled.isEmpty() && !(result instanceof ActionResult.Abandoned))
            event(log.atInfo(), "action.result.late", claim.id(), claim.workspaceId(), claim.kind())
                    .addKeyValue("action.attempt", claim.attempts())
                    .log("Action result arrived after its lease moved on");
        Counter.builder(CoreMetrics.ACTION_ATTEMPTS)
                .description("Outbox attempts by kind and result")
                .tag("kind", claim.kind().name())
                .tag("result", result.getClass().getSimpleName())
                .tag("recorded", Boolean.toString(settled.isPresent()))
                .register(meters)
                .increment();
        settled.ifPresent(end -> recordEnd(meters, end));
        return result;
    }

    /**
     * The result of an action that its workspace, a previous restore hold or the provider of its tool stops now; null when
     * it may run. The workspace decides first, so an admin's pause withholds an action also while the provider pauses the
     * tool. During recovery the executor cannot claim new work.
     *
     * @param mayHaveWritten a write of the action may have reached the provider, and no readback settled it
     */
    private @Nullable ActionResult stopped(
            ActionStore.Claim claim, ActionAdapter adapter, JsonNode payload, boolean mayHaveWritten) {
        Long workspace = claim.workspaceId();
        if (workspace != null
                && workspaces.find(workspace).filter(WorkspaceFacts::active).isEmpty()) {
            switch (adapter.whileInactive(claim.idempotencyKey(), payload)) {
                case WITHHELD -> {
                    // Only a readback can settle a write that may have started.
                    if (!mayHaveWritten) return new ActionResult.Cancelled(ActionStopReason.WORKSPACE_INACTIVE);
                }
                case WAITS -> {
                    return new ActionResult.Defer(UNTIL_RESUME);
                }
                case ADAPTER_DECIDES -> {}
            }
        }
        if (!mayHaveWritten
                && adapter.whileInactive(claim.idempotencyKey(), payload) == InactiveWorkspace.WITHHELD
                && store.queuedBeforeRelease(claim.id())) return new ActionResult.Cancelled(ActionStopReason.SILENCED);
        return adapter instanceof ToolActionAdapter tool && tool.toolPaused(workspace, payload)
                ? new ActionResult.ToolPaused(UNTIL_RESUME)
                : null;
    }

    private static boolean reachedNobody(ActionResult result) {
        return switch (result) {
            case ActionResult.Retry retry -> true;
            case ActionResult.Failed failed -> true;
            case ActionResult.Cancelled cancelled -> cancelled.reason() == ActionStopReason.RECIPIENT_UNAVAILABLE;
            case ActionResult.Done done -> false;
            case ActionResult.NotWritten refused -> false;
            case ActionResult.Defer defer -> false;
            case ActionResult.ToolPaused paused -> false;
            case ActionResult.Reread reread -> false;
            case ActionResult.Absent absent -> false;
            case ActionResult.Uncertain uncertain -> false;
            case ActionResult.Abandoned abandoned -> false;
        };
    }

    /** A result or an end that the database refused, such as a domain row whose end failed. */
    private void recordFailure(String step) {
        recordFailures(step).increment();
    }

    private Counter recordFailures(String step) {
        return Counter.builder(CoreMetrics.ACTION_RECORD_FAILED)
                .description("Outbox results and ends that could not be recorded, by step")
                .tag("step", step)
                .register(meters);
    }

    static void recordEnd(MeterRegistry meters, ActionStore.Settled settled) {
        ActionStopReason reason = settled.reason();
        if (reason == null) return;
        endCounter(meters, settled.kind(), settled.state(), reason).increment();
        if (settled.state() == ActionState.UNCERTAIN)
            event(log.atWarn(), "action.ended.uncertain", settled.id(), settled.workspaceId(), settled.kind())
                    .addKeyValue("action.reason", reason.name())
                    .log("Action ended uncertain");
    }

    /**
     * An outbox event names its action; an instance-level action has no workspace. The keys are the observability
     * contract's names, written here because {@code core} cannot depend on the observability module.
     */
    private static LoggingEventBuilder event(
            LoggingEventBuilder builder, String name, UUID id, @Nullable Long workspaceId, ActionKind kind) {
        LoggingEventBuilder named = builder.addKeyValue("event.name", name)
                .addKeyValue("action.id", id)
                .addKeyValue("action.kind", kind.name());
        return workspaceId == null ? named : named.addKeyValue("workspace.id", workspaceId);
    }

    private static Counter endCounter(
            MeterRegistry meters, ActionKind kind, ActionState state, ActionStopReason reason) {
        return Counter.builder(CoreMetrics.ACTION_ENDED)
                .description("Outbox actions that ended, by kind, state and reason")
                .tag("kind", kind.name())
                .tag("state", state.name())
                .tag("reason", reason.name())
                .register(meters);
    }

    /** Rounded up, so that the next attempt does not meet the end of the same limit. A wrong header holds for a day. */
    public static Duration untilEndOf(ProviderReply.ThrottleException limit) {
        long seconds = Duration.between(Instant.now(), limit.until()).toSeconds() + 1;
        return Duration.ofSeconds(Math.clamp(seconds, 1, Duration.ofDays(1).toSeconds()));
    }

    /** How long an attempt that {@code failure} ended waits: until the end of the provider's limit, else the backoff. */
    public static Duration waitAfter(RuntimeException failure, int attempt) {
        var limit = limitOf(failure);
        return limit == null ? backoff(attempt) : untilEndOf(limit);
    }

    private static ProviderReply.@Nullable ThrottleException limitOf(RuntimeException failure) {
        return ProviderReply.causeOf(failure, ProviderReply.ThrottleException.class);
    }

    /** 30 s, then doubling per attempt, at most an hour. */
    public static Duration backoff(int attempt) {
        return Duration.ofSeconds(Math.min(3600, 30L << Math.min(attempt - 1, 7)));
    }
}
