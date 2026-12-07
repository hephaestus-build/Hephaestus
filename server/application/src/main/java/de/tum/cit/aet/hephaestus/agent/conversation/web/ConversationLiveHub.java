package de.tum.cit.aet.hephaestus.agent.conversation.web;

import com.github.benmanes.caffeine.cache.Caffeine;
import de.tum.cit.aet.hephaestus.agent.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.conversation.ConversationLedgerEvents;
import de.tum.cit.aet.hephaestus.conversation.ConversationLedgerNotifications;
import de.tum.cit.aet.hephaestus.conversation.ConversationReadDTO;
import de.tum.cit.aet.hephaestus.conversation.ConversationScopeFence;
import de.tum.cit.aet.hephaestus.conversation.ConversationScopeFence.Scope;
import de.tum.cit.aet.hephaestus.conversation.ConversationTimeline;
import de.tum.cit.aet.hephaestus.conversation.spi.PersonalConversationChange;
import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization.Capture;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization.OnBusy;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization.Recheck;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.SmartLifecycle;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.ObjectMapper;

/**
 * The live streams of developers' Hephaestus conversations on this replica ({@code docs/contributor/unified-pi-runtime.mdx}
 * § Live updates). Changes arrive with ids only, through the replica's one {@link ConversationLedgerNotifications}
 * connection. One reader thread loads each change once and hands the same event to every stream of its developer in
 * the order it read them, so a stream never receives an older state after a newer one. A stream that falls too far
 * behind, or missed notifications, gets a new snapshot instead. Each read is of one developer's own rows, with the
 * stream's account bound as the owner of its transaction, and only for a developer who has a stream open here.
 *
 * <p>Every frame except the transport retry hint is admitted on its own (SCREEN-CONTRACTS-1.0 § 4).
 * A stream stamps the account's authority when it opens
 * ({@link MentorAuthorization#captureApp}): an active account and a current membership in any role. A member who chose
 * to hide their public activity reads their conversation like any other. The writer rechecks the stamp in the
 * transaction that sends each frame, after the history lock (docs/contributor/transactions.mdx § Lock in one order), and
 * holds its guards through the send: a revocation commits only after a frame that was already admitted. A frame after a
 * revocation is never sent, and the stream closes. A writer that holds an authority row makes the check answer busy:
 * the frame rolls back, waits, and tries again, for up to {@link #BUSY_LIMIT}.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
public class ConversationLiveHub implements ConversationLedgerNotifications.Listener, SmartLifecycle {

    static final String SNAPSHOT = "snapshot";
    static final String TURN = "turn";
    static final String ENTRY = "entry";
    static final String READ = "read";

    private static final Logger log = LoggerFactory.getLogger(ConversationLiveHub.class);

    private static final long HEARTBEAT_INTERVAL_MS = 20_000L;

    /** Limits the streams one developer holds open; CORS does not prevent opening a stream. */
    public static final int MAX_STREAMS_PER_DEVELOPER = 10;

    private static final int QUEUE_CAPACITY = 256;

    /**
     * How long a frame or an opening stream tries again while a writer holds an authority row. Any write to the account
     * or workspace row holds it, such as an item event or a settings save, and most last milliseconds.
     */
    static final Duration BUSY_LIMIT = Duration.ofSeconds(2);

    private static final long BUSY_PAUSE_MS = 25;
    private static final long BUSY_MAX_PAUSE_MS = 400;

    private final ConversationLedgerNotifications notifications;
    private final ConversationTimeline timeline;
    private final PersonalConversationViews personal;
    private final ConversationCapabilities capabilities;
    private final ConversationScopeFence scopeFence;
    private final MentorAuthorization authorization;
    private final OwnerScope owners;
    private final TransactionOperations transactions;

    /** Read-write: the authority guards are row locks, which a read-only transaction cannot take. */
    private final TransactionOperations admissions;

    private final ObjectMapper mapper;
    private final int queueCapacity;
    private final Counter readFailures;

    /** A developer who does not reconnect must leave no permanent retry state. */
    private final Map<Developer, Integer> failedReads = Caffeine.newBuilder()
            .maximumSize(4096)
            .expireAfterAccess(Duration.ofMinutes(10))
            .<Developer, Integer>build()
            .asMap();

    /** Each stream under its account, which owns the conversation. */
    private final Map<Developer, Set<Stream>> streams = new ConcurrentHashMap<>();

    /** Set when the context closes; guarded by {@code streams}. */
    private boolean closing;

    private volatile boolean running;

    private final ExecutorService reader = Executors.newSingleThreadExecutor(
            Thread.ofVirtual().name("conversation-live-reader").factory());
    private final ExecutorService writers = Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicBoolean listening = new AtomicBoolean();

    @Autowired
    public ConversationLiveHub(
            ConversationLedgerNotifications notifications,
            ConversationTimeline timeline,
            PersonalConversationViews personal,
            ConversationCapabilities capabilities,
            ConversationScopeFence scopeFence,
            MentorAuthorization authorization,
            OwnerScope owners,
            PlatformTransactionManager transactionManager,
            ObjectMapper mapper,
            MeterRegistry meters) {
        TransactionTemplate reads = new TransactionTemplate(transactionManager);
        reads.setReadOnly(true);
        this(
                notifications,
                timeline,
                personal,
                capabilities,
                scopeFence,
                authorization,
                owners,
                reads,
                new TransactionTemplate(transactionManager),
                mapper,
                meters,
                QUEUE_CAPACITY);
    }

    ConversationLiveHub(
            ConversationLedgerNotifications notifications,
            ConversationTimeline timeline,
            PersonalConversationViews personal,
            ConversationCapabilities capabilities,
            ConversationScopeFence scopeFence,
            MentorAuthorization authorization,
            OwnerScope owners,
            TransactionOperations transactions,
            TransactionOperations admissions,
            ObjectMapper mapper,
            MeterRegistry meters,
            int queueCapacity) {
        this.notifications = notifications;
        this.timeline = timeline;
        this.personal = personal;
        this.capabilities = capabilities;
        this.scopeFence = scopeFence;
        this.authorization = authorization;
        this.owners = owners;
        this.transactions = transactions;
        this.admissions = admissions;
        this.mapper = mapper;
        this.queueCapacity = queueCapacity;
        this.readFailures = Counter.builder(AgentMetrics.CONVERSATION_LIVE_READ_FAILURES)
                .description("Failed reads or frame preparation for live Hephaestus conversations")
                .register(meters);
        Gauge.builder(
                        AgentMetrics.CONVERSATION_LIVE_STREAMS,
                        streams,
                        open -> open.values().stream()
                                .flatMap(Set::stream)
                                .distinct()
                                .count())
                .description("Live Hephaestus streams open on this server")
                .register(meters);
    }

    private record Developer(@Nullable Long workspaceId, long accountId) {}

    /** What the writer did with one frame. */
    private enum Delivery {
        SENT,
        /** The history's scope moved on: the stream starts over with a snapshot. */
        STALE,
        /** The account's authority changed: the stream closes. */
        REVOKED,
        /** A writer held an authority row for longer than {@link #BUSY_LIMIT}: the stream closes, and the client opens a new one. */
        BUSY;

        /** A stale authority revokes the stream, and a busy one tries again; a current one leaves the frame's outcome. */
        static Delivery after(Recheck recheck, Delivery current) {
            return switch (recheck) {
                case CURRENT -> current;
                case STALE -> REVOKED;
                case BUSY -> BUSY;
            };
        }
    }

    /**
     * One server-sent event, already written.
     *
     * @param current whether the event may still be sent: {@code null} for an event that holds no partial answer
     */
    private record Event(
            Set<ResponseBodyEmitter.DataWithMediaType> data,
            @Nullable Long scopeEpoch,
            @Nullable BooleanSupplier current,
            boolean endsStream) {}

    sealed interface Mount {
        long accountId();

        record Workspace(long id, long accountId) implements Mount {}

        record Personal(ScopeStamp stamp) implements Mount {
            @Override
            public long accountId() {
                return stamp.accountId();
            }
        }
    }

    /** Opens the account's stream. A personal stream carries the stamp that the route admitted. */
    SseEmitter subscribe(Mount mount, SseEmitter emitter) {
        long accountId = mount.accountId();
        Long workspaceId = mount instanceof Mount.Workspace workspace ? workspace.id() : null;
        Audience audience;
        ScopeStamp stamp;
        if (mount instanceof Mount.Personal personalMount) {
            audience = PersonalConversationAccess.audience(accountId);
            stamp = personalMount.stamp();
        } else {
            // The app audience: no connection, and the account's history in the workspace as the container.
            audience = new Audience(Transport.APP, null, "conversation:" + workspaceId + ":" + accountId, null);
            stamp = switch (whileBusy(
                    onBusy -> authorization.captureApp(accountId, audience, workspaceId, onBusy),
                    Capture.Busy.class::isInstance)) {
                case Capture.Stamped(ScopeStamp stamped) -> stamped;
                case Capture.Refused() -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
                case Capture.Busy() -> throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Try again.");
            };
        }
        if (listening.compareAndSet(false, true)) {
            notifications.subscribe(this);
        }
        Stream stream = new Stream(workspaceId, accountId, emitter, audience, stamp);
        emitter.onCompletion(() -> remove(stream));
        emitter.onTimeout(() -> close(stream));
        emitter.onError(failure -> remove(stream));
        synchronized (streams) {
            if (closing) {
                // A stream opened now would hold the web server's graceful shutdown; the client retries the next
                // instance.
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The server is restarting.");
            }
            Set<Stream> own = streams.computeIfAbsent(
                    new Developer(stream.workspaceId, stream.accountId), key -> ConcurrentHashMap.newKeySet());
            if (own.size() >= MAX_STREAMS_PER_DEVELOPER) {
                throw new ResponseStatusException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "Too many live Hephaestus streams are open. Close one and try again.");
            }
            own.add(stream);
            read(() -> snapshot(stream));
        }
        return emitter;
    }

    @Override
    public void personalChanged(PersonalConversationChange change) {
        long account = change.accountId();
        Developer developer = new Developer(null, account);
        synchronized (streams) {
            if (!streams.containsKey(developer)) return;
            read(() -> {
                readFor(
                        developer,
                        null,
                        () -> owned(account, () -> personal.liveTurn(account, change.turnId()))
                                .map(turn -> event(TURN, turn, null)));
                if (change.kind() != PersonalConversationChange.Kind.TURN) {
                    readFor(
                            developer,
                            null,
                            () -> owned(
                                            account,
                                            () -> personal.liveEntry(
                                                    account,
                                                    change.turnId(),
                                                    change.kind() == PersonalConversationChange.Kind.ANSWERED))
                                    .map(entry -> event(ENTRY, entry, null)));
                }
            });
        }
    }

    @Override
    public void turnChanged(ConversationLedgerEvents.TurnChanged change) {
        long workspaceId = change.workspaceId();
        long accountId = change.accountId();
        if (isWatched(workspaceId, accountId)) {
            read(() -> readFor(
                    new Developer(workspaceId, accountId),
                    null,
                    () -> owned(accountId, () -> timeline.liveTurn(workspaceId, accountId, change.turnId()))
                            .map(turn -> new Event(
                                    event(TURN, turn, turn.scopeEpoch()).data(),
                                    turn.scopeEpoch(),
                                    turn.partial() == null
                                            ? null
                                            : () -> timeline.keepsPartial(turn, workspaceId, accountId),
                                    false))));
        }
    }

    @Override
    public void entryChanged(ConversationLedgerEvents.EntryChanged change) {
        long workspaceId = change.workspaceId();
        long accountId = change.accountId();
        if (isWatched(workspaceId, accountId)) {
            change.entryIds()
                    .forEach(entryId -> read(() -> readFor(
                            new Developer(workspaceId, accountId),
                            null,
                            () -> owned(accountId, () -> {
                                long scopeEpoch = timeline.scopeEpoch(workspaceId, accountId);
                                return timeline.liveEntry(workspaceId, accountId, entryId)
                                        .map(entry -> event(ENTRY, entry, scopeEpoch));
                            }))));
        }
    }

    /** Another device of the developer moved the read marker. */
    @Override
    public void readChanged(ConversationLedgerEvents.ReadChanged change) {
        if (isWatched(change.workspaceId(), change.accountId())) {
            read(() -> readFor(
                    new Developer(change.workspaceId(), change.accountId()),
                    null,
                    () -> Optional.of(event(READ, new ConversationReadDTO(change.lastReadAt()), null))));
        }
    }

    /** A removal from the conversation: each of its streams, on either mount, starts over at the new generation. */
    @Override
    public void scopeChanged(@Nullable Long workspaceId, long accountId) {
        Set<Stream> watching = streams.get(new Developer(workspaceId, accountId));
        if (watching != null) {
            watching.forEach(stream -> read(() -> snapshot(stream)));
        }
    }

    /**
     * What the workspace's turns may read changed: each stream of the workspace drops what it has not sent and starts
     * over, so no partial answer from before the change reaches a reader after it. The notifications dropped the
     * partial answers before this runs.
     */
    @Override
    public void contextChanged(ConversationLedgerEvents.ContextChanged change) {
        streams.forEach((developer, watching) -> {
            if (!Objects.equals(developer.workspaceId(), change.workspaceId())
                    || !change.reaches(developer.accountId())) return;
            watching.forEach(stream -> {
                synchronized (stream.queue) {
                    if (!stream.ending) stream.queue.clear();
                }
                read(() -> snapshot(stream));
            });
        });
    }

    /** Changes made while the notification connection was down were missed: every stream starts over. */
    @Override
    public void resync() {
        allStreams().forEach(stream -> read(() -> snapshot(stream)));
    }

    /**
     * Keeps quiet streams open through proxies' idle timeouts. The ping is a frame too: a stream whose authority changed
     * closes on it.
     */
    @Scheduled(fixedRate = HEARTBEAT_INTERVAL_MS, initialDelay = HEARTBEAT_INTERVAL_MS)
    @WorkspaceAgnostic("Writes transport heartbeats to streams whose account is still a member")
    void heartbeat() {
        Event ping = new Event(SseEmitter.event().comment("ping").build(), null, null, false);
        allStreams().stream()
                .filter(stream -> stream.workspaceId != null || stream.hasSnapshot)
                .forEach(stream -> send(stream, ping));
    }

    /** Whether the developer has a stream open on this replica: only then is their change read. */
    private boolean isWatched(long workspaceId, long accountId) {
        return streams.containsKey(new Developer(workspaceId, accountId));
    }

    /** A read of the developer's own rows, in a transaction whose owner is the developer. */
    private <T> T owned(long accountId, Supplier<T> read) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(accountId);
            return read.get();
        }));
    }

    private List<Stream> allStreams() {
        return streams.values().stream().flatMap(Set::stream).distinct().toList();
    }

    private void read(Runnable read) {
        try {
            reader.execute(() -> {
                try {
                    read.run();
                } catch (RuntimeException e) {
                    log.warn(
                            "Could not read a Hephaestus conversation change for its live streams ({})",
                            e.getClass().getSimpleName());
                }
            });
        } catch (RejectedExecutionException shuttingDown) {
            // The replica stops; its streams close with it.
        }
    }

    private void snapshot(Stream stream) {
        readFor(new Developer(stream.workspaceId, stream.accountId), stream, () -> {
            Long workspace = stream.workspaceId;
            var conversation = owned(
                    stream.accountId,
                    () -> workspace == null
                            ? personal.snapshot(stream.accountId)
                            : timeline.conversation(
                                    workspace,
                                    stream.accountId,
                                    capabilities.canAsk(workspace),
                                    capabilities.canDeleteConversation(workspace)));
            return Optional.of(event(SNAPSHOT, conversation, workspace == null ? null : conversation.scopeEpoch()));
        });
    }

    private void readFor(Developer developer, @Nullable Stream snapshotStream, Supplier<Optional<Event>> load) {
        Set<Stream> watching =
                snapshotStream == null ? streams.getOrDefault(developer, Set.of()) : Set.of(snapshotStream);
        List<Stream> recipients = watching.stream()
                .filter(stream -> !stream.closed.get() && !stream.ending)
                .toList();
        if (recipients.isEmpty()) return;

        Optional<Event> frame;
        try {
            frame = load.get();
        } catch (RuntimeException failure) {
            readFailures.increment();
            log.warn(
                    "Could not read a Hephaestus live conversation ({})",
                    failure.getClass().getSimpleName());
            // The sixth failure reaches the cap. A later failure leaves the count at six.
            int failures = failedReads.merge(developer, 1, (previous, first) -> Math.min(previous + first, 6));
            long delay = Math.min(2_000L << (failures - 1), 60_000L);
            long retry = ThreadLocalRandom.current().nextLong(delay * 3 / 4, delay + 1);
            Event hint = new Event(SseEmitter.event().reconnectTime(retry).build(), null, null, true);
            recipients.forEach(stream -> send(stream, hint));
            return;
        }
        if (snapshotStream != null) {
            failedReads.remove(developer);
            // Queue the snapshot before the heartbeat can queue a frame.
            frame.ifPresent(event -> send(snapshotStream, event));
            snapshotStream.hasSnapshot = true;
            return;
        }
        frame.ifPresent(event -> recipients.forEach(stream -> send(stream, event)));
    }

    /** Built once, sent to many streams: a built event is immutable, a builder is not. */
    private Event event(String name, Object value, @Nullable Long scopeEpoch) {
        return new Event(
                SseEmitter.event()
                        .name(name)
                        .data(mapper.writeValueAsString(value))
                        .build(),
                scopeEpoch,
                null,
                false);
    }

    private void send(Stream stream, Event event) {
        boolean drain;
        synchronized (stream.queue) {
            if (stream.closed.get() || stream.ending) {
                return;
            }
            if (event.endsStream()) {
                stream.ending = true;
                stream.queue.clear();
            } else if (stream.queue.size() >= queueCapacity) {
                stream.queue.clear();
                read(() -> snapshot(stream));
                return;
            }
            stream.queue.addLast(event);
            drain = !stream.draining;
            stream.draining = true;
        }
        if (drain) {
            try {
                writers.execute(() -> drain(stream));
            } catch (RejectedExecutionException shuttingDown) {
                close(stream);
            }
        }
    }

    private void drain(Stream stream) {
        while (true) {
            Event event;
            synchronized (stream.queue) {
                event = stream.queue.pollFirst();
                if (event == null) {
                    stream.draining = false;
                    return;
                }
            }
            try {
                if (stream.emitter instanceof ConversationEventEmitter response
                        && !response.awaitInstalled(Duration.ofSeconds(2))) {
                    close(stream);
                    return;
                }
                BooleanSupplier current = event.current();
                if (current != null && !current.getAsBoolean()) {
                    // Read before a context change, which dropped its partial answer; the stream's snapshot follows.
                    continue;
                }
                Delivery delivery = deliver(stream, event);
                if (event.endsStream()) {
                    close(stream);
                    return;
                }
                switch (delivery) {
                    case SENT -> {}
                    case STALE -> {
                        synchronized (stream.queue) {
                            if (!stream.ending) stream.queue.clear();
                        }
                        read(() -> snapshot(stream));
                    }
                    case REVOKED, BUSY -> {
                        close(stream);
                        return;
                    }
                }
            } catch (RuntimeException gone) {
                Throwable cause = gone instanceof UncheckedIOException failure
                        ? Objects.requireNonNullElse(failure.getCause(), gone)
                        : gone;
                log.debug(
                        "Hephaestus live stream closed while sending: {}",
                        cause.getClass().getSimpleName());
                close(stream);
                return;
            }
        }
    }

    /**
     * Sends one frame if the stream's authority is still current, in one transaction. A frame of the history takes the
     * history lock first and rechecks the authority under it, as transactions.mdx orders them. A busy recheck fails only
     * the check, before the handoff, so a try again never sends a frame twice.
     */
    private Delivery deliver(Stream stream, Event event) {
        Runnable handOff = () -> {
            if (stream.closed.get() || (stream.ending && !event.endsStream())) return;
            try {
                stream.emitter.send(event.data());
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        };
        // The hint has no conversation data and must reach the client even if the database is down.
        if (event.endsStream()) {
            handOff.run();
            return Delivery.SENT;
        }
        return whileBusy(
                onBusy -> {
                    Long epoch = event.scopeEpoch();
                    Long workspace = stream.workspaceId;
                    if (epoch == null || workspace == null) {
                        Recheck recheck = authorization.recheck(stream.stamp, stream.audience, onBusy);
                        if (recheck == Recheck.CURRENT) handOff.run();
                        return Delivery.after(recheck, Delivery.SENT);
                    }
                    // Not read when the scope moved on or the stream closed: then the frame is stale, not revoked.
                    AtomicReference<Recheck> recheck = new AtomicReference<>(Recheck.CURRENT);
                    boolean sent = scopeFence.admit(
                            new Scope(workspace, stream.accountId, epoch),
                            () -> {
                                if (stream.closed.get()) return false;
                                recheck.set(authorization.recheck(stream.stamp, stream.audience, onBusy));
                                return recheck.get() == Recheck.CURRENT;
                            },
                            handOff);
                    return Delivery.after(recheck.get(), sent ? Delivery.SENT : Delivery.STALE);
                },
                Delivery.BUSY::equals);
    }

    /**
     * Runs {@code attempt} in a new transaction, and again while it answers busy, with a growing pause, for up to
     * {@link #BUSY_LIMIT}. A busy answer rolls its transaction back, so the pause holds no lock. Each try rechecks the
     * authority, so a revocation that held the row ends as a refusal. Every try but the last passes {@link OnBusy#RETRY}:
     * only the last try's busy answer fails the frame, and only it counts as busy. An interrupt, at shutdown, ends the
     * tries: during the pause between tries it counts no busy answer, and during the last try's own reads it counts one.
     *
     * @return the first answer that is not busy, or the busy answer at the limit or on an interrupt
     */
    private <T> T whileBusy(Function<OnBusy, T> attempt, Predicate<T> busy) {
        long deadline = System.nanoTime() + BUSY_LIMIT.toNanos();
        long pause = BUSY_PAUSE_MS;
        while (true) {
            // The last try is the one after which the next pause would end past the limit.
            boolean last = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(pause) - deadline > 0;
            OnBusy onBusy = last ? OnBusy.FAIL_WORK : OnBusy.RETRY;
            T answer = Objects.requireNonNull(admissions.execute(status -> {
                T tried = attempt.apply(onBusy);
                if (busy.test(tried)) status.setRollbackOnly();
                return tried;
            }));
            if (!busy.test(answer) || last) return answer;
            try {
                Thread.sleep(pause);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return answer;
            }
            pause = Math.min(pause * 2, BUSY_MAX_PAUSE_MS);
        }
    }

    private void close(Stream stream) {
        remove(stream);
        try {
            stream.emitter.complete();
        } catch (RuntimeException alreadyComplete) {
            // The client went away or the container timed the request out.
        }
    }

    private void remove(Stream stream) {
        if (!stream.closed.compareAndSet(false, true)) {
            return;
        }
        synchronized (streams) {
            Developer developer = new Developer(stream.workspaceId, stream.accountId);
            Optional.ofNullable(streams.get(developer)).ifPresent(own -> {
                own.remove(stream);
                if (own.isEmpty()) {
                    streams.remove(developer);
                }
            });
        }
        synchronized (stream.queue) {
            stream.queue.clear();
        }
    }

    /**
     * Ends every stream when this context stops, in the default phase, before the web server's graceful shutdown: an
     * open stream would hold that phase until its timeout. A lifecycle phase, unlike a context event, belongs to this
     * context alone, so a child context that closes ends no stream here. The browser reconnects to the next instance,
     * and the new stream opens with a snapshot.
     */
    @Override
    public void stop() {
        endStreams();
        running = false;
    }

    @Override
    public void start() {
        synchronized (streams) {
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
        synchronized (streams) {
            closing = true;
        }
        new ArrayList<>(allStreams()).forEach(this::close);
    }

    @PreDestroy
    void shutdown() {
        endStreams();
        reader.shutdownNow();
        writers.shutdown();
        try {
            if (!writers.awaitTermination(5, TimeUnit.SECONDS)) {
                writers.shutdownNow();
            }
        } catch (InterruptedException e) {
            writers.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private static final class Stream {

        final @Nullable Long workspaceId;
        final long accountId;
        final SseEmitter emitter;
        final Audience audience;
        final ScopeStamp stamp;
        final Deque<Event> queue = new ArrayDeque<>();
        final AtomicBoolean closed = new AtomicBoolean();
        volatile boolean ending;
        volatile boolean hasSnapshot;

        /** Guarded by {@link #queue}: a writer is sending this stream's queue. */
        boolean draining;

        Stream(@Nullable Long workspaceId, long accountId, SseEmitter emitter, Audience audience, ScopeStamp stamp) {
            this.workspaceId = workspaceId;
            this.accountId = accountId;
            this.emitter = emitter;
            this.audience = audience;
            this.stamp = stamp;
        }
    }
}
