package de.tum.cit.aet.hephaestus.reviews.review.live;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService.Reader;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService.Seen;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.SmartLifecycle;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * The open streams of this server that follow a review.
 *
 * <p>A wake says only that a review may have changed. Each stream then reads its own reader's state from the database,
 * and sends one event if the cursor of that state is new. So a lost, doubled or late wake never gives a wrong page. The
 * same read checks the access again. A stream whose reader lost it ends without an event, and so does one whose state
 * could not be read: the browser opens it again, and the route decides.
 *
 * <p>A stream holds no database connection between its reads.
 */
@Component
@ConditionalOnServerRole
public class ReviewProgressHub implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(ReviewProgressHub.class);

    static final int STREAMS_PER_ACCOUNT = 10;
    private static final int STREAMS_PER_SERVER = 2_000;

    /** The pooled connections that the checks of all streams use at once. */
    private static final int CHECKS_AT_ONCE = 2;

    private static final Duration STREAM_TIMEOUT = Duration.ofMinutes(30);
    private static final long HEARTBEAT_INTERVAL_MS = 20_000L;
    private static final Duration COALESCE_WINDOW = Duration.ofSeconds(1);

    private final ReviewLiveQueryService live;
    private final int streamsPerServer;
    private final Duration coalesceWindow;
    private final Supplier<SseEmitter> emitters;
    private final Counter opened;
    private final Counter refused;
    private final Counter limited;
    private final Counter changed;
    private final Counter sendFailed;
    private final Counter accessEnded;
    private final Counter checkFailed;

    /** Guards the three fields below it. */
    private final Object registry = new Object();

    private final Map<UUID, Set<Stream>> streams = new ConcurrentHashMap<>();
    private final Map<Long, Integer> perAccount = new ConcurrentHashMap<>();
    private boolean closing;

    private volatile boolean running;
    private final Set<UUID> pending = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean allPending = new AtomicBoolean();
    private final Semaphore checks = new Semaphore(CHECKS_AT_ONCE);
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    @Autowired
    public ReviewProgressHub(ReviewLiveQueryService live, MeterRegistry meters) {
        this(live, meters, STREAMS_PER_SERVER, COALESCE_WINDOW, () -> new SseEmitter(STREAM_TIMEOUT.toMillis()));
    }

    ReviewProgressHub(
            ReviewLiveQueryService live,
            MeterRegistry meters,
            int streamsPerServer,
            Duration coalesceWindow,
            Supplier<SseEmitter> emitters) {
        this.live = live;
        this.streamsPerServer = streamsPerServer;
        this.coalesceWindow = coalesceWindow;
        this.emitters = emitters;
        this.opened = requests(meters, "opened");
        this.refused = requests(meters, "refused");
        this.limited = requests(meters, "limited");
        this.changed = events(meters, "changed");
        this.sendFailed = events(meters, "send_failed");
        this.accessEnded = events(meters, "access_ended");
        this.checkFailed = events(meters, "check_failed");
        Gauge.builder(PracticeMetrics.REVIEW_STREAMS, perAccount, ReviewProgressHub::total)
                .description("Open streams of running reviews on this server")
                .register(meters);
    }

    /**
     * Opens a stream for a reader that the request admitted to the route.
     *
     * @param after the cursor of the state that the reader has. Any other text counts as a state that is not current
     * @throws EntityNotFoundException as the read beside the stream answers for this reader
     */
    public SseEmitter subscribe(Reader reader, @Nullable String after) {
        SseEmitter emitter = emitters.get();
        Stream stream = new Stream(reader, emitter);
        emitter.onCompletion(() -> remove(stream));
        emitter.onTimeout(() -> end(stream));
        emitter.onError(failure -> remove(stream));
        // Registered before the first read: a change that commits during that read wakes this stream.
        register(stream);
        stream.lock.lock();
        try {
            Optional<Seen> seen = live.check(reader, null);
            if (seen.isEmpty()) {
                refused.increment();
                throw new EntityNotFoundException("Review", reader.reviewId().toString());
            }
            stream.seen = seen.orElseThrow();
            opened.increment();
            if (stream.seen.cursor().equals(after))
                send(stream, SseEmitter.event().comment("connected"));
            else sendChanged(stream);
            return emitter;
        } catch (RuntimeException failure) {
            remove(stream);
            throw failure;
        } finally {
            stream.lock.unlock();
        }
    }

    private void register(Stream stream) {
        synchronized (registry) {
            if (closing) {
                // A stream opened now would hold the web server's graceful shutdown.
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The server is restarting.");
            }
            long account = stream.reader.accountId();
            int own = perAccount.getOrDefault(account, 0);
            if (own >= STREAMS_PER_ACCOUNT || openStreams() >= streamsPerServer) {
                limited.increment();
                throw new ResponseStatusException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "Too many reviews are followed at once. Read the review again from time to time instead.");
            }
            perAccount.put(account, own + 1);
            streams.computeIfAbsent(stream.reader.reviewId(), id -> ConcurrentHashMap.newKeySet())
                    .add(stream);
        }
    }

    /** Checks the streams of the review soon. Wakes within one window give one check. */
    void wake(UUID reviewId) {
        if (streams.containsKey(reviewId) && pending.add(reviewId))
            afterWindow(() -> {
                pending.remove(reviewId);
                streams.getOrDefault(reviewId, Set.of()).forEach(this::schedule);
            });
    }

    /** Checks every stream soon: many reviews changed at once, or wakes may have been lost. */
    void wakeAll() {
        if (allPending.compareAndSet(false, true))
            afterWindow(() -> {
                allPending.set(false);
                all().forEach(this::schedule);
            });
    }

    private void afterWindow(Runnable check) {
        CompletableFuture.delayedExecutor(coalesceWindow.toMillis(), TimeUnit.MILLISECONDS, executor)
                .execute(check);
    }

    /** Keeps each quiet stream open through the proxy's idle timeout, and finds what no wake reports. */
    @Scheduled(fixedRate = HEARTBEAT_INTERVAL_MS, initialDelay = HEARTBEAT_INTERVAL_MS)
    @WorkspaceAgnostic("Checks each stream's own reader and review again, in that stream's workspace")
    void heartbeat() {
        all().forEach(stream -> {
            stream.pingDue.set(true);
            schedule(stream);
        });
    }

    private void schedule(Stream stream) {
        if (stream.closed.get() || !stream.checkPending.compareAndSet(false, true)) return;
        try {
            executor.execute(LoggingUtils.inWorkspace(stream.reader.workspaceId(), () -> check(stream)));
        } catch (RejectedExecutionException stopping) {
            stream.checkPending.set(false);
        }
    }

    private void check(Stream stream) {
        stream.lock.lock();
        try {
            // Cleared before the read: a wake during it asks for one more.
            stream.checkPending.set(false);
            if (stream.closed.get()) return;
            boolean ping = stream.pingDue.getAndSet(false);
            Optional<Seen> now = read(stream);
            if (now.isEmpty()) {
                end(stream);
                return;
            }
            var before = stream.seen;
            stream.seen = now.orElseThrow();
            // A stream can close while its state is read.
            if (stream.closed.get()) return;
            if (before == null || !before.cursor().equals(stream.seen.cursor())) sendChanged(stream);
            // Only a heartbeat pings, so a stream never shows that something changed which its reader may not see.
            else if (ping) send(stream, SseEmitter.event().comment("ping"));
        } finally {
            stream.lock.unlock();
        }
    }

    /** Empty when the reader lost the access, or when nobody could confirm it. */
    private Optional<Seen> read(Stream stream) {
        checks.acquireUninterruptibly();
        try {
            var now = live.check(stream.reader, stream.seen);
            if (now.isEmpty()) accessEnded.increment();
            return now;
        } catch (RuntimeException failure) {
            checkFailed.increment();
            log.warn(
                    "Ending a review stream whose state could not be read: error={}",
                    failure.getClass().getSimpleName());
            return Optional.empty();
        } finally {
            checks.release();
        }
    }

    private void sendChanged(Stream stream) {
        String cursor = stream.seen == null ? "" : stream.seen.cursor();
        if (send(stream, SseEmitter.event().id(cursor).name("changed").data("{\"cursor\":\"" + cursor + "\"}")))
            changed.increment();
    }

    private boolean send(Stream stream, SseEmitter.SseEventBuilder event) {
        try {
            stream.emitter.send(event);
            return true;
        } catch (Exception failure) {
            log.debug("Review stream send failed: {}", failure.toString());
            sendFailed.increment();
            end(stream);
            return false;
        }
    }

    private void end(Stream stream) {
        remove(stream);
        try {
            stream.emitter.complete();
        } catch (RuntimeException ignored) {
            // Already completed: the client went away or the container timed the request out.
        }
    }

    private void remove(Stream stream) {
        if (!stream.closed.compareAndSet(false, true)) return;
        synchronized (registry) {
            var ofReview = streams.get(stream.reader.reviewId());
            // A stream that was refused at its registration is not here.
            if (ofReview == null || !ofReview.remove(stream)) return;
            if (ofReview.isEmpty()) streams.remove(stream.reader.reviewId());
            perAccount.computeIfPresent(stream.reader.accountId(), (account, count) -> count == 1 ? null : count - 1);
        }
    }

    private List<Stream> all() {
        return streams.values().stream().flatMap(Set::stream).toList();
    }

    int openStreams() {
        return total(perAccount);
    }

    private static int total(Map<Long, Integer> perAccount) {
        return perAccount.values().stream().mapToInt(Integer::intValue).sum();
    }

    @Override
    public void start() {
        synchronized (registry) {
            closing = false;
        }
        running = true;
    }

    /** Ends every stream in the default phase, before the web server's graceful shutdown waits for them. */
    @Override
    public void stop() {
        endStreams();
        running = false;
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
        synchronized (registry) {
            closing = true;
        }
        all().forEach(this::end);
    }

    @PreDestroy
    void shutdown() {
        endStreams();
        executor.shutdownNow();
    }

    private static Counter requests(MeterRegistry meters, String outcome) {
        return Counter.builder(PracticeMetrics.REVIEW_STREAM_REQUESTS)
                .description("Requests to follow a review")
                .tag("outcome", outcome)
                .register(meters);
    }

    private static Counter events(MeterRegistry meters, String outcome) {
        return Counter.builder(PracticeMetrics.REVIEW_STREAM_EVENTS)
                .description("What the streams of running reviews did")
                .tag("outcome", outcome)
                .register(meters);
    }

    private static final class Stream {
        final Reader reader;
        final SseEmitter emitter;
        final ReentrantLock lock = new ReentrantLock();
        final AtomicBoolean checkPending = new AtomicBoolean();
        final AtomicBoolean pingDue = new AtomicBoolean();
        final AtomicBoolean closed = new AtomicBoolean();

        /** Guarded by {@link #lock}. */
        @Nullable
        Seen seen;

        Stream(Reader reader, SseEmitter emitter) {
            this.reader = reader;
            this.emitter = emitter;
        }
    }
}
