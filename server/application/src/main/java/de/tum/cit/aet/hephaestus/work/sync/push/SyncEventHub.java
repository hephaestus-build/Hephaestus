package de.tum.cit.aet.hephaestus.work.sync.push;

import de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.metrics.IntegrationCoreMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.SmartLifecycle;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.ObjectMapper;

/**
 * Manages workspace-scoped SSE subscribers and coalesced sync notifications.
 *
 * <p>The workspace filter admits a stream once, and the stream outlives that check. So each hint and each heartbeat asks
 * {@link StandingWorkspaceAccess} again before it is sent. The streams of one account in the workspace share the answer
 * for one coalescing window, and a stream that is later asks again. A stream whose account lost the access ends without
 * the event, and so does one whose access could not be read: the browser reconnects through the filter, which decides.
 */
@Component
@ConditionalOnServerRole
public class SyncEventHub implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(SyncEventHub.class);

    private static final long EMITTER_TIMEOUT_MS = Duration.ofMinutes(30).toMillis();
    private static final int QUEUE_CAPACITY = 64;

    /** Limits credentialed cross-origin connection exhaustion; CORS does not prevent opening SSE streams. */
    private static final int MAX_EMITTERS_PER_WORKSPACE = 20;

    private static final String EVENT_NAME = "sync";
    private static final long HEARTBEAT_INTERVAL_MS = 20_000L;
    private static final Duration DEFAULT_COALESCE_WINDOW = Duration.ofSeconds(1);

    private final ObjectMapper objectMapper;
    private final StandingWorkspaceAccess standingAccess;
    private final Duration coalesceWindow;
    private final Supplier<SseEmitter> emitterFactory;
    private final Counter subscriptionsAccepted;
    private final Counter subscriptionsRejected;
    private final Counter subscriptionsFailed;
    private final Counter eventsDelivered;
    private final Counter eventsDropped;
    private final Counter eventsFailed;
    private final Counter accessUnreadable;

    private final AtomicBoolean capWarned = new AtomicBoolean(false);

    /** Set when the context closes; guarded by {@code subscribersByWorkspace}. */
    private boolean closing;

    private volatile boolean running;

    private final Map<Long, Set<Subscriber>> subscribersByWorkspace = new ConcurrentHashMap<>();

    private final ExecutorService writerExecutor = Executors.newVirtualThreadPerTaskExecutor();

    private final Map<CoalesceKey, SyncEventHint> pendingHints = new ConcurrentHashMap<>();
    private final Set<CoalesceKey> pendingFlushes = ConcurrentHashMap.newKeySet();

    /** Selects the production constructor when the package-private test constructor is also present. */
    @Autowired
    public SyncEventHub(
            ObjectMapper objectMapper, MeterRegistry meterRegistry, StandingWorkspaceAccess standingAccess) {
        this(
                objectMapper,
                meterRegistry,
                standingAccess,
                DEFAULT_COALESCE_WINDOW,
                () -> new SseEmitter(EMITTER_TIMEOUT_MS));
    }

    SyncEventHub(
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry,
            StandingWorkspaceAccess standingAccess,
            Duration coalesceWindow,
            Supplier<SseEmitter> emitterFactory) {
        this.objectMapper = objectMapper;
        this.standingAccess = standingAccess;
        this.coalesceWindow = coalesceWindow;
        this.emitterFactory = emitterFactory;
        this.subscriptionsAccepted =
                counter(meterRegistry, IntegrationCoreMetrics.INTEGRATION_SYNC_SSE_SUBSCRIPTIONS, "accepted");
        this.subscriptionsRejected =
                counter(meterRegistry, IntegrationCoreMetrics.INTEGRATION_SYNC_SSE_SUBSCRIPTIONS, "rejected");
        this.subscriptionsFailed =
                counter(meterRegistry, IntegrationCoreMetrics.INTEGRATION_SYNC_SSE_SUBSCRIPTIONS, "failed");
        this.eventsDelivered = counter(meterRegistry, IntegrationCoreMetrics.INTEGRATION_SYNC_SSE_EVENTS, "delivered");
        this.eventsDropped = counter(meterRegistry, IntegrationCoreMetrics.INTEGRATION_SYNC_SSE_EVENTS, "dropped");
        this.eventsFailed = counter(meterRegistry, IntegrationCoreMetrics.INTEGRATION_SYNC_SSE_EVENTS, "error");
        this.accessUnreadable =
                counter(meterRegistry, IntegrationCoreMetrics.INTEGRATION_SYNC_SSE_EVENTS, "access_unreadable");
        Gauge.builder(
                        IntegrationCoreMetrics.INTEGRATION_SYNC_SSE_SUBSCRIBERS,
                        subscribersByWorkspace,
                        subscribers -> subscribers.values().stream()
                                .mapToInt(Set::size)
                                .sum())
                .description("Currently active sync-observability SSE subscribers on this server replica")
                .register(meterRegistry);
    }

    /** @param accountId the account that the request was admitted for, whose access every later event checks again */
    public SseEmitter subscribe(long workspaceId, long accountId) {
        SseEmitter emitter = emitterFactory.get();
        Subscriber subscriber = new Subscriber(workspaceId, accountId, emitter);

        emitter.onCompletion(() -> deregister(subscriber));
        emitter.onTimeout(() -> {
            deregister(subscriber);
            safeComplete(emitter);
        });
        emitter.onError(throwable -> deregister(subscriber));

        synchronized (subscribersByWorkspace) {
            if (closing) {
                // A stream opened now would hold the web server's graceful shutdown; the client retries the next
                // instance.
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The server is restarting.");
            }
            Set<Subscriber> subscribers =
                    subscribersByWorkspace.computeIfAbsent(workspaceId, key -> ConcurrentHashMap.newKeySet());
            if (subscribers.size() >= MAX_EMITTERS_PER_WORKSPACE) {
                if (capWarned.compareAndSet(false, true)) {
                    log.warn(
                            "Sync SSE emitter cap ({}) reached for a workspace; rejecting new stream",
                            MAX_EMITTERS_PER_WORKSPACE);
                }
                subscriptionsRejected.increment();
                throw new ResponseStatusException(
                        HttpStatus.TOO_MANY_REQUESTS, "Too many live sync streams. Close one and try again.");
            }
            subscribers.add(subscriber);
        }

        subscriber.writeLock.lock();
        try {
            emitter.send(SseEmitter.event().comment("connected"));
            subscriptionsAccepted.increment();
        } catch (Exception e) {
            log.debug("Sync SSE initial flush failed; not registering: {}", e.toString());
            subscriptionsFailed.increment();
            deregister(subscriber);
            safeComplete(emitter);
        } finally {
            subscriber.writeLock.unlock();
        }
        return emitter;
    }

    /** Coalesces the latest hint per workspace, connection, and scope. */
    public void publish(long workspaceId, SyncEventHint hint) {
        CoalesceKey key = new CoalesceKey(workspaceId, hint.connectionId(), hint.scope());
        pendingHints.put(key, hint);
        if (pendingFlushes.add(key)) {
            scheduleFlush(key);
        }
    }

    /** After shutdown the writer rejects the flush, which is moot: every subscriber is already gone. */
    private void scheduleFlush(CoalesceKey key) {
        Executor afterWindow =
                CompletableFuture.delayedExecutor(coalesceWindow.toMillis(), TimeUnit.MILLISECONDS, writerExecutor);
        CompletableFuture.runAsync(LoggingUtils.inWorkspace(key.workspaceId(), () -> flush(key)), afterWindow)
                .exceptionally(failure -> {
                    log.atWarn()
                            .addKeyValue(StructuredLogKeys.WORKSPACE_ID, key.workspaceId())
                            .log("Sync SSE flush failed: {}", failure.toString());
                    return null;
                });
    }

    private void flush(CoalesceKey key) {
        pendingFlushes.remove(key);
        SyncEventHint hint = pendingHints.remove(key);
        if (hint != null) {
            fanOut(key.workspaceId(), hint);
        }
    }

    private void fanOut(long workspaceId, SyncEventHint hint) {
        Set<Subscriber> subscribers = subscribersByWorkspace.get(workspaceId);
        if (subscribers == null || subscribers.isEmpty()) {
            return;
        }
        Map<Long, AccessRead> reads = new HashMap<>();
        for (Subscriber subscriber : subscribers) {
            enqueueHint(subscriber, new PendingHint(hint, readFor(subscriber, reads)));
        }
    }

    private AccessRead readFor(Subscriber subscriber, Map<Long, AccessRead> reads) {
        return reads.computeIfAbsent(
                subscriber.accountId, accountId -> new AccessRead(subscriber.workspaceId, accountId));
    }

    private void enqueueHint(Subscriber subscriber, PendingHint hint) {
        if (subscriber.closed.get()) {
            return;
        }
        synchronized (subscriber.queue) {
            if (subscriber.queue.size() >= QUEUE_CAPACITY) {
                subscriber.queue.pollFirst(); // drop-oldest
                eventsDropped.increment();
            }
            subscriber.queue.addLast(hint);
        }
        scheduleDrain(subscriber);
    }

    private void scheduleDrain(Subscriber subscriber) {
        if (subscriber.draining.compareAndSet(false, true)) {
            try {
                writerExecutor.execute(LoggingUtils.inWorkspace(subscriber.workspaceId, () -> drain(subscriber)));
            } catch (RejectedExecutionException e) {
                subscriber.draining.set(false);
            }
        }
    }

    private void drain(Subscriber subscriber) {
        subscriber.writeLock.lock();
        try {
            while (true) {
                PendingHint pending;
                synchronized (subscriber.queue) {
                    pending = subscriber.queue.pollFirst();
                }
                if (pending == null) {
                    break;
                }
                if (!mayReceive(subscriber, pending.access()) || !sendHint(subscriber, pending.hint())) {
                    return; // the subscriber is deregistered
                }
            }
        } finally {
            subscriber.writeLock.unlock();
            subscriber.draining.set(false);
            boolean more;
            synchronized (subscriber.queue) {
                more = !subscriber.queue.isEmpty();
            }
            if (more && !subscriber.closed.get()) {
                scheduleDrain(subscriber);
            }
        }
    }

    /** Whether the next event may go to the subscriber. If not, its stream has ended. */
    private boolean mayReceive(Subscriber subscriber, AccessRead access) {
        if (subscriber.closed.get()) {
            return false;
        }
        if (access.stands()) {
            return !subscriber.closed.get(); // the stream can close while the read runs
        }
        deregister(subscriber);
        safeComplete(subscriber.emitter);
        return false;
    }

    private boolean sendHint(Subscriber subscriber, SyncEventHint hint) {
        try {
            String json = objectMapper.writeValueAsString(hint);
            subscriber.emitter.send(SseEmitter.event().name(EVENT_NAME).data(json));
            eventsDelivered.increment();
            return true;
        } catch (Exception e) {
            log.debug("Sync SSE send failed; deregistering: {}", e.toString());
            eventsFailed.increment();
            deregister(subscriber);
            safeComplete(subscriber.emitter);
            return false;
        }
    }

    /** Keeps quiet streams alive through the proxy's idle timeout. */
    @Scheduled(fixedRate = HEARTBEAT_INTERVAL_MS, initialDelay = HEARTBEAT_INTERVAL_MS)
    @WorkspaceAgnostic("Checks each stream's own workspace access again and writes a heartbeat")
    void sendHeartbeats() {
        for (Set<Subscriber> subscribers : subscribersByWorkspace.values()) {
            Map<Long, AccessRead> reads = new HashMap<>();
            for (Subscriber subscriber : subscribers) {
                if (subscriber.closed.get()) {
                    continue;
                }
                if (!subscriber.heartbeatPending.compareAndSet(false, true)) {
                    continue;
                }
                AccessRead access = readFor(subscriber, reads);
                try {
                    writerExecutor.execute(
                            LoggingUtils.inWorkspace(subscriber.workspaceId, () -> sendPing(subscriber, access)));
                } catch (RejectedExecutionException ignored) {
                    subscriber.heartbeatPending.set(false);
                }
            }
        }
    }

    private void sendPing(Subscriber subscriber, AccessRead access) {
        subscriber.writeLock.lock();
        try {
            if (!mayReceive(subscriber, access)) {
                return;
            }
            subscriber.emitter.send(SseEmitter.event().comment("ping"));
        } catch (Exception e) {
            log.debug("Sync SSE heartbeat failed; deregistering: {}", e.toString());
            deregister(subscriber);
            safeComplete(subscriber.emitter);
        } finally {
            subscriber.writeLock.unlock();
            subscriber.heartbeatPending.set(false);
        }
    }

    private void deregister(Subscriber subscriber) {
        if (!subscriber.closed.compareAndSet(false, true)) {
            return;
        }
        synchronized (subscribersByWorkspace) {
            Set<Subscriber> subscribers = subscribersByWorkspace.get(subscriber.workspaceId);
            if (subscribers != null) {
                subscribers.remove(subscriber);
                if (subscribers.isEmpty()) {
                    subscribersByWorkspace.remove(subscriber.workspaceId, subscribers);
                }
            }
        }
    }

    private static void safeComplete(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (RuntimeException ignored) {
            // Already completed: the client went away or the container timed the request out.
        }
    }

    /**
     * Ends every stream when this context stops, in the default phase, before the web server's graceful shutdown: an
     * open stream would hold that phase until its timeout. A lifecycle phase, unlike a context event, belongs to this
     * context alone, so a child context that closes ends no stream here. The browser reconnects to the next instance,
     * and the client re-reads its workspace on the new stream.
     */
    @Override
    public void stop() {
        endStreams();
        running = false;
    }

    @Override
    public void start() {
        synchronized (subscribersByWorkspace) {
            closing = false;
        }
        running = true;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return SmartLifecycle.DEFAULT_PHASE;
    }

    private void endStreams() {
        synchronized (subscribersByWorkspace) {
            closing = true;
        }
        for (Set<Subscriber> subscribers : new ArrayList<>(subscribersByWorkspace.values())) {
            for (Subscriber subscriber : new ArrayList<>(subscribers)) {
                deregister(subscriber);
                safeComplete(subscriber.emitter);
            }
        }
    }

    @PreDestroy
    void shutdown() {
        endStreams();
        writerExecutor.shutdown();
        try {
            if (!writerExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                writerExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            writerExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    int subscriberCount(long workspaceId) {
        Set<Subscriber> subscribers = subscribersByWorkspace.get(workspaceId);
        return subscribers == null ? 0 : subscribers.size();
    }

    private static Counter counter(MeterRegistry meterRegistry, String name, String outcome) {
        return Counter.builder(name)
                .description("Sync-observability SSE transport outcomes")
                .tag("outcome", outcome)
                .register(meterRegistry);
    }

    private record CoalesceKey(long workspaceId, Long connectionId, String scope) {}

    private record PendingHint(SyncEventHint hint, AccessRead access) {}

    /**
     * The access of one account in one workspace, read when the first of its streams needs it and shared by the rest for
     * one coalescing window. An event that waited longer behind a slow stream reads again.
     */
    private final class AccessRead {

        private final long workspaceId;
        private final long accountId;
        private boolean read;
        private long readAt;
        private boolean stands;

        AccessRead(long workspaceId, long accountId) {
            this.workspaceId = workspaceId;
            this.accountId = accountId;
        }

        synchronized boolean stands() {
            if (!read || System.nanoTime() - readAt > coalesceWindow.toNanos()) {
                stands = readNow();
                // The window starts when the read ends, so the streams that waited for a slow read share its answer.
                readAt = System.nanoTime();
                read = true;
            }
            return stands;
        }

        /** A failed read answers no: an event is never sent on an access that nobody confirmed. */
        private boolean readNow() {
            try {
                boolean current = standingAccess.mayAdminister(workspaceId, accountId);
                if (!current) {
                    log.debug("Ending sync streams: reason=accessLost, workspaceId={}", workspaceId);
                }
                return current;
            } catch (RuntimeException e) {
                log.warn(
                        "Ending sync streams: reason=accessUnreadable, workspaceId={}, error={}",
                        workspaceId,
                        e.getClass().getSimpleName());
                accessUnreadable.increment();
                return false;
            }
        }
    }

    private static final class Subscriber {

        final long workspaceId;
        final long accountId;
        final SseEmitter emitter;
        final Deque<PendingHint> queue = new ArrayDeque<>();
        final ReentrantLock writeLock = new ReentrantLock();
        final AtomicBoolean draining = new AtomicBoolean(false);
        final AtomicBoolean heartbeatPending = new AtomicBoolean(false);
        final AtomicBoolean closed = new AtomicBoolean(false);

        Subscriber(long workspaceId, long accountId, SseEmitter emitter) {
            this.workspaceId = workspaceId;
            this.accountId = accountId;
            this.emitter = emitter;
        }
    }
}
