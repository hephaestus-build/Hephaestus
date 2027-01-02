package de.tum.cit.aet.hephaestus.context.sync.inbox;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException.WorkspacePaused;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import jakarta.annotation.PreDestroy;
import java.io.Serial;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.LivenessState;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Handles the provider events in the inbox. A claim leases the oldest due event of a scope ({@link
 * ProviderEventStore#claim}), runs its handler under the handler timeout, and ends the lease: done, retried later, or a
 * failed event. {@link ProviderEventClaimers} claim on their own threads. The claimer cancels the periodic renewal
 * before it records the outcome, so the lease can expire while that write stalls. The reaper takes back an expired lease, but not while a
 * transaction holds its row lock.
 *
 * <p>A handler that outlives the handler timeout is interrupted. One that stops within {@link #HANDLER_STOP_GRACE}
 * counts as a failed attempt. One that does not stop could keep writing beside the next event of its scope, so this
 * server breaks its liveness and keeps the lease while the thread lives: Kubernetes restarts the Pod, the thread dies
 * with it, and the lease expires.
 */
@Component
@ConditionalOnServerRole
public class ProviderEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(ProviderEventConsumer.class);

    /** How long a lease lasts without a renewal. */
    static final Duration LEASE = Duration.ofMinutes(2);

    private static final Duration RENEWAL = Duration.ofSeconds(30);

    /** How long an interrupted handler may take to stop before this server breaks its liveness. */
    static final Duration HANDLER_STOP_GRACE = Duration.ofSeconds(30);

    /**
     * How long a stopping server waits for an interrupted handler; it fits {@link ProviderEventClaimers#SHUTDOWN_RELEASE}.
     */
    private static final Duration SHUTDOWN_STOP_GRACE = Duration.ofSeconds(2);

    private final ProviderEventStore store;
    private final ProviderEventClaimers.Slots slots;
    private final ProviderEventHandlerResolver resolver;
    private final List<ProviderEventProof> proofs;
    private final ProviderEventDispatch inbox;
    private final ProviderEventErrorHandler failures;
    private final EventTraceContext traceContext;
    private final ProviderEventMetrics metrics;
    private final ProviderEventNotifications notifications;
    private final ProviderEventConsumerProperties properties;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /** Set once the claimers stop: an interrupted handler then gets the shorter grace, and breaks no liveness. */
    private final AtomicBoolean stopping = new AtomicBoolean();

    private final ExecutorService handlers = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService renewals = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("provider-event-renewal").daemon(true).factory());
    private volatile @Nullable Instant lastHandledAt;
    private volatile @Nullable Instant lastFailedAt;

    public ProviderEventConsumer(
            ProviderEventStore store,
            ProviderEventHandlerResolver resolver,
            List<ProviderEventProof> proofs,
            ProviderEventDispatch inbox,
            ProviderEventErrorHandler failures,
            EventTraceContext traceContext,
            ProviderEventMetrics metrics,
            ProviderEventNotifications notifications,
            ProviderEventConsumerProperties properties,
            ApplicationEventPublisher events,
            Clock clock) {
        this.store = store;
        this.slots = new ProviderEventClaimers.Slots(properties.concurrency(), resolver);
        this.resolver = resolver;
        this.proofs = proofs;
        this.inbox = inbox;
        this.failures = failures;
        this.traceContext = traceContext;
        this.metrics = metrics;
        this.notifications = notifications;
        this.properties = properties;
        this.events = events;
        this.clock = clock;
    }

    /** Called by the claimers when the server stops, before they interrupt the handlers that still run. */
    void stopping() {
        stopping.set(true);
    }

    @PreDestroy
    void close() {
        renewals.shutdownNow();
        handlers.shutdownNow();
    }

    @Nullable
    Instant lastHandledAt() {
        return lastHandledAt;
    }

    @Nullable
    Instant lastFailedAt() {
        return lastFailedAt;
    }

    /** Returns events with expired leases to the queue. An event that used its attempts becomes a failed event. */
    public void reap() {
        var reaped = store.reapExpired(properties.retry().maxAttempts());
        if (!reaped.isEmpty()) {
            log.warn("Took back expired provider event leases: count={}", reaped.size());
            notifications.queued();
            reaped.stream().filter(ProviderEventStore.Reaped::dead).forEach(failures::leaseExpired);
        }
    }

    private static void reportExpired(String reason, int count) {
        if (count == 0) return;
        log.atWarn()
                .addKeyValue("event.name", "provider_event.wait_expired")
                .addKeyValue("reason", reason)
                .addKeyValue("count", count)
                .log("Deleted provider events that waited too long");
    }

    /**
     * Deletes the handled events and the failed events, each after its retention. An event that waits for a credential or
     * for the resume of its workspace has the retention of a failed event.
     */
    public void deleteEnded() {
        Instant now = clock.instant();
        try {
            int deleted = store.deleteEnded(
                    now.minus(properties.handledRetention()), now.minus(properties.failedEventRetention()));
            log.debug("Deleted ended provider events: count={}", deleted);
            var expired = store.deleteWaiting(now.minus(properties.failedEventRetention()));
            reportExpired("credential_refused", expired.credential());
            reportExpired("workspace_suspended", expired.resume());
        } catch (RuntimeException failure) {
            metrics.retentionFailed();
            log.atWarn()
                    .addKeyValue("event.name", "provider_event.retention_failed")
                    .addKeyValue("error.type", failure.getClass().getName())
                    .log("Provider event retention failed; the next pass deletes what this one left");
        }
    }

    /**
     * Claims one due event and handles it on this thread.
     *
     * @return whether an event was claimed
     */
    public boolean claimAndHandle() {
        Optional<ProviderEventStore.Assignment> assignment;
        try {
            assignment = slots.claim(store, LEASE);
        } catch (RuntimeException failure) {
            metrics.claimFailed();
            // A claim that cannot start its transaction, such as on a full pool, fails as a TransactionException.
            // The claimer waits for the next poll; it must not end.
            log.warn(
                    "Provider event claim failed: error.type={}",
                    failure.getClass().getName());
            return false;
        }
        if (assignment.isEmpty()) return false;
        var reserved = assignment.orElseThrow();
        var claimed = reserved.event();
        try {
            notifications.process(claimed.id(), () -> handle(claimed));
        } catch (RuntimeException failure) {
            // The outcome could not be recorded; the lease expires and the reaper returns the event.
            log.warn(
                    "Provider event outcome not recorded: eventId={}, error.type={}",
                    claimed.id(),
                    failure.getClass().getName());
        } finally {
            slots.finished(reserved);
        }
        return true;
    }

    void handle(ProviderEventStore.Claimed claimed) {
        handle(
                claimed,
                task -> renewals.scheduleAtFixedRate(
                        task, RENEWAL.toMillis(), RENEWAL.toMillis(), TimeUnit.MILLISECONDS));
    }

    void handle(ProviderEventStore.Claimed claimed, Function<Runnable, Future<?>> scheduleRenewal) {
        InboxOwners.scope(claimed.workspaceId()).run(() -> handleBound(claimed, scheduleRenewal));
    }

    private void handleBound(ProviderEventStore.Claimed claimed, Function<Runnable, Future<?>> scheduleRenewal) {
        ProviderEvent event = claimed.event();
        metrics.received(event, claimed.attempt());
        AtomicReference<@Nullable Throwable> failure = new AtomicReference<>();
        AtomicReference<ProviderEventDispatch.@Nullable Outcome> handled = new AtomicReference<>();
        Runnable handler = () -> traceContext.process(event, () -> {
            try {
                handled.set(dispatch(claimed));
            } catch (Throwable thrown) {
                if (thrown instanceof VirtualMachineError && !(thrown instanceof StackOverflowError)) throw thrown;
                failure.set(thrown);
            }
        });
        Future<?> renewal = scheduleRenewal.apply(OrganizationJobs.capture(() -> renew(claimed)));
        long start = System.nanoTime();
        try {
            try {
                new BoundedRun(OrganizationJobs.capture(handler)).await(claimed);
            } finally {
                renewal.cancel(false);
            }
        } catch (TimeoutException ignored) {
            if (dropIfFenced(claimed, start)) return;
            metrics.handled(event, ProviderEventMetrics.Outcome.TIMED_OUT, System.nanoTime() - start);
            lastFailedAt = clock.instant();
            failures.handleFailure(claimed, new HandlerTimeoutException(properties.handlerTimeout()));
            return;
        } catch (InterruptedException stopping) {
            // The server stops: the handler stops with it, and the event goes back without spending an attempt.
            if (!store.release(claimed.id(), claimed.leaseEpoch())) dropIfFenced(claimed, start);
            Thread.currentThread().interrupt();
            return;
        } catch (ExecutionException crashed) {
            rethrowError(crashed);
            failure.set(crashed);
        }
        Throwable thrown = failure.get();
        if (thrown != null) {
            failed(claimed, thrown, start);
            return;
        }
        ProviderEventDispatch.Outcome result = handled.get();
        if (result == null) {
            // The handler was disabled between selection and dispatch. Preserve the due time and retry budget.
            if (!store.release(claimed.id(), claimed.leaseEpoch())) dropIfFenced(claimed, start);
            return;
        }
        if (!result.erased() && !complete(claimed, result.unanswered())) {
            waitForResume(claimed, start);
            return;
        }
        var unanswered = result.unanswered();
        if (unanswered != null) metrics.unanswered(event.subject(), unanswered);
        if (!result.handled()) {
            metrics.handled(event, ProviderEventMetrics.Outcome.SKIPPED, System.nanoTime() - start);
            return;
        }
        metrics.handled(event, ProviderEventMetrics.Outcome.COMPLETED, System.nanoTime() - start);
        lastHandledAt = clock.instant();
        Long workspaceId = claimed.workspaceId();
        if (workspaceId != null) {
            // Liveness watermark: the event arrived and was dispatched, also when its handler did nothing with it.
            try {
                events.publishEvent(new Event.Processed(
                        workspaceId,
                        result.handler().tool(),
                        result.handler().eventName(),
                        event.details().connectionId()));
            } catch (RuntimeException readerFailure) {
                log.warn(
                        "Could not report completed event: eventId={}, error.type={}",
                        claimed.id(),
                        readerFailure.getClass().getName());
            }
        }
    }

    private static final class UnparseableEventSubjectException extends PayloadParsingException {
        @Serial
        private static final long serialVersionUID = 1L;

        UnparseableEventSubjectException() {
            super("The inbox subject has no route");
        }
    }

    private boolean complete(ProviderEventStore.Claimed claimed, @Nullable Unanswered unanswered) {
        return unanswered == null
                ? store.complete(claimed.id(), claimed.leaseEpoch())
                : store.completeUnanswered(claimed.id(), claimed.leaseEpoch(), unanswered);
    }

    private ProviderEventDispatch.@Nullable Outcome dispatch(ProviderEventStore.Claimed claimed) {
        ProviderEvent event = claimed.event();
        return new DispatchWorkspaceLog(claimed.workspaceId()).call(() -> {
            Optional<EventHandler> handler = resolver.dispatch(event.subject());
            if (handler.isEmpty()) {
                if (resolver.parse(event.subject()).isEmpty()) throw new UnparseableEventSubjectException();
                return null;
            }
            EventHandler resolved = handler.get();
            var proof = proofs.stream()
                    .filter(candidate -> candidate.owns(event.subject()))
                    .findFirst()
                    .orElse(null);
            Event.Connection connection = proof == null ? null : proof.prove(claimed.workspaceId(), event);
            var outcome = proof != null && connection == null
                    ? new ProviderEventDispatch.Outcome(resolved, false, false, null)
                    : inbox.dispatch(claimed, resolved, connection);
            if (!outcome.handled()) {
                log.info(
                        "Skipped event: reason=routeNotAdmitted, scopeId={}, route={}",
                        claimed.workspaceId(),
                        resolver.routeLabel(event.subject()));
            }
            return outcome;
        });
    }

    private void failed(ProviderEventStore.Claimed claimed, Throwable thrown, long start) {
        if (dropIfFenced(claimed, start)) return;
        ProviderEvent event = claimed.event();
        Throwable cause = ProviderEventErrorHandler.diagnosticCause(thrown);
        if (cause instanceof ProviderEventPausedException || cause instanceof WorkspacePaused) {
            waitForResume(claimed, start);
            return;
        }
        if (cause instanceof ProviderEventBusyException busy) {
            if (!retryContention(claimed, thrown, start)) return;
            log.atDebug()
                    .addKeyValue("event.name", "integration.event.retry")
                    .addKeyValue("integration.operation", "write-fence")
                    .addKeyValue("reason", busy.reason().tag)
                    .addKeyValue("integration.event.id", claimed.id())
                    .addKeyValue("workspace.id", claimed.workspaceId())
                    .log("Provider event waits for its write fence");
            return;
        }
        if (ProviderEventErrorHandler.isLockContention(thrown)) {
            if (!retryContention(claimed, thrown, start)) return;
            // Contention, not a handler fault, so it spends no retry budget. A lock cycle that PostgreSQL cannot see,
            // such as one thread that waits on its own other connection, recurs on every attempt: it warns once the
            // event has been claimed as often as a failing handler may fail.
            boolean recurring = claimed.attempt() >= properties.retry().maxAttempts();
            (recurring ? log.atWarn() : log.atDebug())
                    .addKeyValue("event.name", "integration.event.retry")
                    .addKeyValue("reason", "lock_contention")
                    .addKeyValue("integration.event.id", claimed.id())
                    .addKeyValue("workspace.id", claimed.workspaceId())
                    .addKeyValue("integration.delivery", claimed.attempt())
                    .log("Provider event waits for a lock");
            return;
        }
        // Exception messages can contain raw provider payloads. Log only the failure type.
        // One failed attempt is a retry, at WARN with its delivery count; the failed event is the verdict, at ERROR.
        var logged = log.atWarn()
                .addKeyValue("event.name", "integration.event.attempt_failed")
                .addKeyValue("integration.operation", "handle")
                .addKeyValue("integration.event.id", claimed.id())
                .addKeyValue("integration.route", resolver.routeLabel(event.subject()))
                .addKeyValue("integration.delivery", claimed.attempt())
                .addKeyValue("error.type", thrown.getClass().getName());
        if (claimed.workspaceId() != null) logged = logged.addKeyValue("workspace.id", claimed.workspaceId());
        Throwable diagnostic = ProviderEventErrorHandler.diagnosticCause(thrown);
        String state = ProviderEventErrorHandler.sqlState(thrown);
        if (state != null) logged = logged.addKeyValue("db.response.status_code", state);
        if (claimed.attempt() <= 1) {
            logged = logged.addKeyValue("error.root_type", diagnostic.getClass().getName())
                    .addKeyValue("error.stack_trace", ProviderEventErrorHandler.diagnosticFrames(diagnostic));
        }
        logged.log("Provider event handler failed");
        metrics.handled(event, ProviderEventMetrics.Outcome.FAILED, System.nanoTime() - start);
        lastFailedAt = clock.instant();
        failures.handleFailure(claimed, thrown);
    }

    /**
     * No failure of the event: it goes back unspent, and the claim passes over it until the workspace or the connection resumes. The
     * handler then runs again and skips the steps that it committed before the pause.
     */
    private void waitForResume(ProviderEventStore.Claimed claimed, long start) {
        if (!store.release(claimed.id(), claimed.leaseEpoch())) {
            dropIfFenced(claimed, start);
            return;
        }
        log.atDebug()
                .addKeyValue("event.name", "integration.event.paused")
                .addKeyValue("integration.event.id", claimed.id())
                .addKeyValue("workspace.id", claimed.workspaceId())
                .log("Provider event waits for the resume of its workspace or connection");
    }

    private boolean retryContention(ProviderEventStore.Claimed claimed, Throwable failure, long start) {
        boolean retried = failures.handleFailure(claimed, failure);
        metrics.handled(
                claimed.event(),
                retried ? ProviderEventMetrics.Outcome.RETRIED : ProviderEventMetrics.Outcome.FAILED,
                System.nanoTime() - start);
        if (!retried) lastFailedAt = clock.instant();
        return retried;
    }

    private boolean dropIfFenced(ProviderEventStore.Claimed claimed, long start) {
        try {
            store.assertLease(claimed.id(), claimed.leaseEpoch());
            return false;
        } catch (ProviderEventFenceException fenced) {
            metrics.dropped(claimed.event(), fenced.reason(), System.nanoTime() - start);
            log.atInfo()
                    .addKeyValue("event.name", "integration.event.dropped")
                    .addKeyValue("reason", fenced.reason().tag)
                    .addKeyValue("workspace.id", claimed.workspaceId())
                    .addKeyValue("integration.event.id", claimed.id())
                    .log("Provider event work dropped");
            return true;
        }
    }

    private void renew(ProviderEventStore.Claimed claimed) {
        try {
            if (!store.renew(claimed.id(), claimed.leaseEpoch(), LEASE)) {
                log.debug("Provider event renewal skipped a locked or replaced lease: eventId={}", claimed.id());
            }
        } catch (RuntimeException failure) {
            log.warn(
                    "Provider event lease renewal failed: eventId={}, error.type={}",
                    claimed.id(),
                    failure.getClass().getName());
        }
    }

    private void timedOut(ProviderEventStore.Claimed claimed, boolean stopped) {
        // A handler that stopped hands its event back for another delivery; one that did not stop breaks this replica.
        var logged = (stopped ? log.atWarn() : log.atError())
                .addKeyValue("event.name", "integration.event.timed_out")
                .addKeyValue(
                        "integration.route", resolver.routeLabel(claimed.event().subject()))
                .addKeyValue("integration.delivery", claimed.attempt())
                .addKeyValue(
                        "integration.handler_timeout",
                        properties.handlerTimeout().toString())
                .addKeyValue("integration.handler_stopped", stopped);
        if (claimed.workspaceId() != null) logged = logged.addKeyValue("workspace.id", claimed.workspaceId());
        if (stopped) {
            logged.log("Handler timed out; its event returns to the inbox");
            return;
        }
        logged.log("Handler timed out and did not stop; this replica restarts and keeps the event until then");
        breakLiveness();
    }

    /** A handler's Error, such as an OutOfMemoryError, ends the claimer: it is no failure of the event. */
    @SuppressWarnings("PMD.PreserveStackTrace") // The wrapper only carries the handler thread's Error across.
    private static void rethrowError(ExecutionException crashed) {
        if (crashed.getCause() instanceof Error error) throw error;
    }

    /** Restarts this replica through Kubernetes, so a handler thread that would not stop dies with the Pod. */
    private void breakLiveness() {
        if (stopping.get()) return;
        AvailabilityChangeEvent.publish(events, this, LivenessState.BROKEN);
    }

    private Duration stopGrace() {
        // While the server stops, the release has to fit its shutdown wait.
        Duration grace = stopping.get() ? SHUTDOWN_STOP_GRACE : HANDLER_STOP_GRACE;
        Duration timeout = properties.handlerTimeout();
        return timeout.compareTo(grace) < 0 ? timeout : grace;
    }

    /** A handler on a thread of its own: the claimer waits for it at most a bound, and can stop it. */
    private final class BoundedRun {

        private final CountDownLatch ended = new CountDownLatch(1);
        private final AtomicBoolean started = new AtomicBoolean();
        private final Future<?> future;

        BoundedRun(Runnable body) {
            this.future = handlers.submit(() -> {
                started.set(true);
                try {
                    body.run();
                } finally {
                    ended.countDown();
                }
            });
        }

        void await(ProviderEventStore.Claimed claimed)
                throws TimeoutException, InterruptedException, ExecutionException {
            try {
                future.get(properties.handlerTimeout().toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException | InterruptedException interrupted) {
                boolean stopped = stop();
                try {
                    if (interrupted instanceof TimeoutException) timedOut(claimed, stopped);
                    else if (!stopped) breakLiveness();
                } finally {
                    // Keep renewing until the handler can no longer write beside another server.
                    if (!stopped) awaitEnd();
                }
                throw interrupted;
            }
        }

        /** Interrupts the handler and waits the stop grace for its thread to end; true when no thread runs it. */
        boolean stop() {
            future.cancel(true);
            boolean interrupted = Thread.interrupted();
            long deadline = System.nanoTime() + stopGrace().toNanos();
            try {
                while (true) {
                    long remaining = deadline - System.nanoTime();
                    try {
                        if (ended.await(Math.max(0, remaining), TimeUnit.NANOSECONDS)) return true;
                        return !started.get();
                    } catch (InterruptedException again) {
                        interrupted = true;
                    }
                }
            } finally {
                if (interrupted) Thread.currentThread().interrupt();
            }
        }

        /** Waits until the handler's thread ends, through every interrupt, and keeps the caller's interrupt. */
        void awaitEnd() {
            boolean interrupted = Thread.interrupted();
            try {
                while (true) {
                    try {
                        ended.await();
                        return;
                    } catch (InterruptedException again) {
                        interrupted = true;
                    }
                }
            } finally {
                if (interrupted) Thread.currentThread().interrupt();
            }
        }
    }
}
