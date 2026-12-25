package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.JsonNode;

/** Stores one event for a workspace and claims until the consumer has handled it, as the claimers would. */
public final class StoredEventHandling {

    private static final byte[] EMPTY = "{}".getBytes(StandardCharsets.UTF_8);

    private StoredEventHandling() {}

    /** A handler of {@code key} that does the {@code work} of a test. */
    static ProviderEventHandler<JsonNode> handler(EventTypeKey key, Consumer<EventAttempt> work) {
        return new ProviderEventHandler<>() {
            @Override
            public EventTypeKey key() {
                return key;
            }

            @Override
            public Class<JsonNode> payloadType() {
                return JsonNode.class;
            }

            @Override
            public void handle(JsonNode payload, EventAttempt attempt) {
                work.accept(attempt);
            }
        };
    }

    /** Does {@code work} as the handling of a {@link #leased} event. Returns whether it erased that event. */
    public static boolean dispatch(
            ProviderEventDispatch inbox, long id, int leaseEpoch, Instant receivedAt, Consumer<EventAttempt> work) {
        var event = new ProviderEvent("test.event", Map.of(), EMPTY, receivedAt);
        return dispatch(inbox, id, leaseEpoch, event, handler(new EventTypeKey(IntegrationKind.GITHUB, "test"), work));
    }

    /** Handles {@code event} as the one that a {@link #leased} row holds. */
    public static boolean dispatch(
            ProviderEventDispatch inbox,
            long id,
            int leaseEpoch,
            ProviderEvent event,
            ProviderEventHandler<?> handler) {
        return dispatch(inbox, new ProviderEventStore.Claimed(id, null, event, 1, 0, leaseEpoch, null), handler);
    }

    /** Handles the event, again as the inbox does when a person's erasure, also one of another test, held it. */
    public static boolean dispatch(
            ProviderEventDispatch inbox, ProviderEventStore.Claimed claimed, ProviderEventHandler<?> handler) {
        return dispatch(inbox, claimed, handler, (attempt, handling) -> handling.run());
    }

    /** The same, where {@code admission} lets the handler run. */
    public static boolean dispatch(
            ProviderEventDispatch inbox,
            ProviderEventStore.Claimed claimed,
            ProviderEventHandler<?> handler,
            BiConsumer<EventAttempt, Runnable> admission) {
        return await().pollInSameThread()
                .atMost(Duration.ofSeconds(30))
                .ignoreExceptionsMatching(failure -> failure instanceof ProviderEventBusyException busy
                        && busy.reason() == ProviderEventBusyException.Reason.ERASURE)
                .until(() -> Optional.of(inbox.dispatch(claimed, handler, admission)), Optional::isPresent)
                .orElseThrow();
    }

    /** One attempt to handle a {@link #leased} event. It fails while a person's erasure runs. */
    static boolean dispatchOnce(ProviderEventDispatch inbox, long id, Consumer<EventAttempt> work) {
        var event = new ProviderEvent("test.event", Map.of(), EMPTY, Instant.now());
        return inbox.dispatch(
                new ProviderEventStore.Claimed(id, null, event, 1, 0, 1, null),
                handler(new EventTypeKey(IntegrationKind.GITHUB, "test"), work),
                (attempt, handling) -> handling.run());
    }

    public static ProviderEventHandlerResolver dispatcher(
            ProviderEventHandlerRegistry registry, List<SubjectParser> parsers) {
        return new ProviderEventHandlerResolver(registry, new ProviderEventSubjects(parsers));
    }

    /** Runs the claim query with a share of two leases for each workspace, and returns its measured plan. */
    static List<String> explainClaim(
            JdbcTemplate jdbc, List<String> providers, List<String> keys, Duration lease, boolean relax) {
        var claim = Arrays.stream(ProviderEventRepository.class.getDeclaredMethods())
                .filter(method -> method.getName().equals("claim"))
                .findFirst()
                .orElseThrow();
        String sql = Objects.requireNonNull(claim.getAnnotation(Query.class)).value();
        return new NamedParameterJdbcTemplate(jdbc)
                .query(
                        "EXPLAIN (ANALYZE, BUFFERS) " + sql.replaceAll(":#\\{#search\\.(\\w+)\\(\\)}", ":$1"),
                        new MapSqlParameterSource()
                                .addValue("leaseSeconds", lease.toSeconds())
                                .addValue("providers", providers)
                                .addValue("fullProvider", "")
                                .addValue("allowance", 2)
                                .addValue("relax", relax)
                                .addValue("served", "{}")
                                .addValue("keys", keys)
                                .addValue("skipped", "{}")
                                .addValue("afterTime", Timestamp.from(Instant.EPOCH))
                                .addValue("afterId", 0L),
                        (row, line) -> Objects.requireNonNull(row.getString(1)));
    }

    /** Claims once on a fresh server. The caller controls the lifetime of the lease. */
    public static Optional<ProviderEventStore.Claimed> claim(
            ProviderEventStore store, ProviderEventHandlerResolver resolver, Duration lease) {
        return new ProviderEventClaimers.Slots(1, resolver)
                .claim(store, lease)
                .map(ProviderEventStore.Assignment::event);
    }

    /** Stores one event for a workspace, or an installation event, and returns its id. */
    public static long stored(ProviderEventStore store, JdbcTemplate jdbc, @Nullable Long workspaceId, String subject) {
        String delivery = UUID.randomUUID().toString();
        var provider = IntegrationKind.valueOf(
                subject.substring(0, subject.indexOf('.')).toUpperCase(Locale.ROOT));
        store.store(
                List.of(new InboxArrivals.Arrival(workspaceId, provider, subject, delivery, false, Map.of(), EMPTY)));
        Long id = jdbc.queryForObject("SELECT id FROM provider_event WHERE delivery_key = ?", Long.class, delivery);
        if (id == null) throw new IllegalStateException("The event was not stored");
        return id;
    }

    /** A synthetic lease for tests that invoke the dispatch boundary directly. */
    public static long leased(ProviderEventStore store, JdbcTemplate jdbc, @Nullable Long workspaceId, String subject) {
        long id = stored(store, jdbc, workspaceId, subject);
        jdbc.update(
                "UPDATE provider_event SET state='LEASED', lease_epoch=1, leased_until=clock_timestamp()+interval '5 minutes' WHERE id=?",
                id);
        return id;
    }

    /** @return the state the event ended in: DONE, or QUEUED for a retry, or DEAD */
    public static String handle(
            ProviderEventStore store,
            ProviderEventConsumer consumer,
            JdbcTemplate jdbc,
            @Nullable Long workspaceId,
            String subject,
            byte[] payload) {
        String delivery = UUID.randomUUID().toString();
        var provider = IntegrationKind.valueOf(
                subject.substring(0, subject.indexOf('.')).toUpperCase(Locale.ROOT));
        store.store(
                List.of(new InboxArrivals.Arrival(workspaceId, provider, subject, delivery, false, Map.of(), payload)));
        for (int attempt = 0; attempt < 100; attempt++) {
            String state = jdbc.queryForObject(
                    "SELECT state FROM provider_event WHERE delivery_key = ?", String.class, delivery);
            if (!"QUEUED".equals(state) || !consumer.claimAndHandle()) {
                return Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT state FROM provider_event WHERE delivery_key = ?", String.class, delivery));
            }
        }
        throw new IllegalStateException("The event was not handled");
    }

    /** Starts two claimer threads, as a server runs them, for a test that receives over HTTP. The caller stops them. */
    public static ProviderEventClaimers runningClaimers(
            ProviderEventConsumer consumer, ProviderEventNotifications notifications) {
        var claimers =
                new ProviderEventClaimers(consumer, notifications, ProviderEventConsumerPropertiesFixture.defaults());
        claimers.start();
        return claimers;
    }
}
