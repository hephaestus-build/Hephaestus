package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventRepository.BacklogRow;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventRepository.ClaimSearch;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventRepository.ClaimedRow;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventRepository.ReapedRow;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import io.micrometer.core.instrument.MeterRegistry;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationContext;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * The inbox of one test. Its consumer is the server's, with the server's handlers, limits and statements, but it
 * claims, takes back and measures only events of the workspaces and the deliveries that the test names. So it handles no
 * event of a test beside it, and a claim that finds nothing says that the test has nothing due.
 */
public final class OwnInbox implements AutoCloseable {

    /** The lock of each class that stores an event of GitHub without a workspace, or runs the retention of the inbox. */
    public static final String INSTALLATION_EVENTS = "the installation events of GitHub";

    /**
     * The locks of the counters of the webhooks that a provider sends. A class that asserts how much one of them rose
     * holds the lock of its provider, and a class that only sends such webhooks reads it.
     */
    public static final String GITHUB_WEBHOOKS = "the webhook counters of GitHub";

    public static final String GITLAB_WEBHOOKS = "the webhook counters of GitLab";
    public static final String OUTLINE_WEBHOOKS = "the webhook counters of Outline";
    public static final String SLACK_WEBHOOKS = "the webhook counters of Slack";

    private static final String OWN = " AND (workspace_id = ANY(CAST(:ownWorkspaces AS bigint[]))"
            + " OR delivery_key = ANY(CAST(:ownDeliveries AS text[])))";

    /** The backlog joins the standing of the workspaces, which has a workspace_id too. */
    private static final String OWN_BACKLOG = OWN.replace("workspace_id", "e.workspace_id");

    private final Set<Long> workspaces = ConcurrentHashMap.newKeySet();
    private final Set<String> deliveries = ConcurrentHashMap.newKeySet();
    private final ProviderEventRepository ownEvents;
    private final PersonDataCopyFence copyFence;
    private final NamedParameterJdbcTemplate jdbc;
    private final ProviderEventStore store;
    private final ProviderEventDispatch dispatch;
    private final ProviderEventConsumer consumer;

    public OwnInbox(ApplicationContext context) {
        jdbc = new NamedParameterJdbcTemplate(context.getBean(JdbcTemplate.class));
        var notifications = context.getBean(ProviderEventNotifications.class);
        ownEvents = over(
                ProviderEventRepository.class,
                context.getBean(ProviderEventRepository.class),
                Map.of(
                        "claim", search -> claim((ClaimSearch) search[0]),
                        "backlog", _ -> backlog(),
                        "reapExpired", maxAttempts -> reapExpired((int) maxAttempts[0])));
        copyFence = waitingFor(context.getBean(PersonDataCopyFence.class));
        var target = new ProviderEventStore(
                ownEvents,
                context.getBean(ObjectMapper.class),
                notifications,
                copyFence,
                context.getBean(ProviderEventSubjects.class),
                context.getBean(WorkspaceLocks.class));
        // The proxy opens the transactions of the store, as in the server.
        store = (ProviderEventStore) context.getAutowireCapableBeanFactory()
                .initializeBean(target, "ownInboxStore" + System.identityHashCode(target));
        dispatch = new ProviderEventDispatch(
                store,
                context.getBean(TransactionTemplate.class),
                context.getBean(ObjectMapper.class),
                context.getBean(ProviderEventConsumerProperties.class));
        consumer = new ProviderEventConsumer(
                store,
                context.getBean(ProviderEventHandlerResolver.class),
                context.getBeanProvider(ProviderEventInterceptor.class)
                        .orderedStream()
                        .toList(),
                dispatch,
                errorHandler(context),
                context.getBean(EventTraceContext.class),
                context.getBean(ProviderEventMetrics.class),
                context.getBean(ProcessedEventListener.class),
                notifications,
                context.getBean(ProviderEventConsumerProperties.class),
                context,
                context.getBean(Clock.class));
    }

    /** From now on, the events of this workspace are the test's own. */
    public void ownWorkspace(@Nullable Long workspaceId) {
        workspaces.add(Objects.requireNonNull(workspaceId));
    }

    /**
     * From now on, the event with this delivery key is the test's own, also when it names no workspace. The events of
     * GitHub without a workspace have one order for the whole instance, so its test holds {@link #INSTALLATION_EVENTS}.
     */
    public void ownDelivery(String deliveryKey) {
        deliveries.add(deliveryKey);
    }

    /** Deletes the events of GitHub without a workspace that an earlier test left. An open one holds back the next. */
    public static void forgetInstallationEvents(JdbcTemplate jdbc) {
        jdbc.update("DELETE FROM provider_event WHERE provider = 'github' AND workspace_id IS NULL");
    }

    /** The server's repository, whose claim, reaper and backlog see only the events of the test. */
    ProviderEventRepository events() {
        return ownEvents;
    }

    PersonDataCopyFence copyFence() {
        return copyFence;
    }

    public ProviderEventConsumer consumer() {
        return consumer;
    }

    public ProviderEventStore store() {
        return store;
    }

    ProviderEventDispatch dispatch() {
        return dispatch;
    }

    /** How many events of the test are in one of the {@code states}. */
    public long count(String... states) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM provider_event WHERE state IN (:states)" + OWN,
                own().addValue("states", List.of(states)),
                Long.class));
    }

    /** Stops what the consumer started. Stop its claimers before. */
    @Override
    public void close() {
        consumer.close();
    }

    /**
     * An erasure of a test beside this one does not send an event back: the handling waits for its end. An erasure of
     * this thread sends it back, as in the server.
     */
    private static PersonDataCopyFence waitingFor(PersonDataCopyFence fence) {
        return over(PersonDataCopyFence.class, fence, Map.of("tryHoldForCapture", _ -> {
            if (fence.tryHoldForCapture()) return true;
            try {
                fence.holdForCapture();
                return true;
            } catch (IllegalStateException ownErasure) {
                return false;
            }
        }));
    }

    /**
     * A part of a handler that holds the server's own fence sends its event back while an erasure of any test runs. The
     * event is then due again at the end of that erasure, not after the backoff. An erasure of this thread leaves the
     * backoff, as in the server.
     */
    private ProviderEventErrorHandler errorHandler(ApplicationContext context) {
        return new ProviderEventErrorHandler(
                context.getBean(ProviderEventConsumerProperties.class),
                context.getBean(MeterRegistry.class),
                store,
                context.getBean(Clock.class)) {
            @Override
            public boolean handleFailure(ProviderEventStore.Claimed claimed, Throwable failure) {
                boolean retried = super.handleFailure(claimed, failure);
                if (!retried
                        || !(diagnosticCause(failure) instanceof ProviderEventBusyException busy)
                        || busy.reason() != ProviderEventBusyException.Reason.ERASURE) return retried;
                try (var _ = copyFence.capture()) {
                    jdbc.update(
                            "UPDATE provider_event SET available_at = clock_timestamp()"
                                    + " WHERE id = :id AND state = 'QUEUED'",
                            Map.of("id", claimed.id()));
                } catch (IllegalStateException ownErasure) {
                    return true;
                }
                return true;
            }
        };
    }

    /** The {@code bean}, but {@code own} answers the methods that it names. */
    private static <T> T over(Class<T> type, T bean, Map<String, Function<Object[], Object>> own) {
        return type.cast(Proxy.newProxyInstance(
                type.getClassLoader(), new Class<?>[] {type}, (_, method, arguments) -> {
                    var answer = own.get(method.getName());
                    if (answer != null) return answer.apply(arguments);
                    try {
                        return method.invoke(bean, arguments);
                    } catch (InvocationTargetException failure) {
                        throw Objects.requireNonNull(failure.getCause());
                    }
                }));
    }

    private Optional<ClaimedRow> claim(ClaimSearch search) {
        return jdbc
                .query(
                        ownStatement("claim", "WHERE e.state = 'QUEUED'", OWN)
                                .replaceAll(":#\\{#search\\.(\\w+)\\(\\)}", ":$1"),
                        own().addValue("leaseSeconds", search.leaseSeconds())
                                .addValue("providers", search.providers())
                                .addValue("fullProvider", search.fullProvider())
                                .addValue("allowance", search.allowance())
                                .addValue("relax", search.relax())
                                .addValue("served", array(List.of(search.served())))
                                .addValue("keys", search.keys())
                                .addValue("skipped", array(List.of(search.skipped())))
                                .addValue("afterTime", Timestamp.from(search.afterTime()))
                                .addValue("afterId", search.afterId()),
                        (row, _) -> (ClaimedRow) new OwnClaim(row))
                .stream()
                .findFirst();
    }

    private List<ReapedRow> reapExpired(int maxAttempts) {
        return jdbc.query(
                ownStatement("reapExpired", "WHERE state = 'LEASED'", OWN),
                own().addValue("maxAttempts", maxAttempts),
                (row, _) -> new OwnReaped(
                        row.getLong("id"),
                        row.getObject("workspaceId", Long.class),
                        row.getString("subject"),
                        row.getInt("attempt"),
                        ProviderEventState.valueOf(row.getString("state"))));
    }

    private List<BacklogRow> backlog() {
        return jdbc.query(
                ownStatement("backlog", "WHERE state IN ('QUEUED', 'LEASED', 'DEAD')", OWN_BACKLOG),
                own(),
                (row, _) -> new OwnBacklog(
                        row.getString("provider"),
                        ProviderEventState.valueOf(row.getString("state")),
                        row.getLong("events"),
                        row.getLong("oldestDueSeconds"),
                        row.getLong("oldestLockWaitSeconds"),
                        row.getLong("newestFailedEpochSeconds")));
    }

    /** The statement of the server, which searches only the events of the test. */
    private static String ownStatement(String name, String search, String own) {
        String sql = Arrays.stream(ProviderEventRepository.class.getDeclaredMethods())
                .filter(method -> method.getName().equals(name))
                .map(method -> Objects.requireNonNull(method.getAnnotation(Query.class))
                        .value())
                .findFirst()
                .orElseThrow();
        if (!sql.contains(search))
            throw new IllegalStateException("The statement " + name + " searches in another way");
        return sql.replace(search, search + own);
    }

    private MapSqlParameterSource own() {
        return new MapSqlParameterSource()
                .addValue("ownWorkspaces", array(workspaces))
                .addValue("ownDeliveries", array(deliveries));
    }

    private static String array(Iterable<?> values) {
        return StreamSupport.stream(values.spliterator(), false)
                .map(value -> "\"" + value + "\"")
                .collect(Collectors.joining(",", "{", "}"));
    }

    private static @Nullable Instant instant(ResultSet row, String column) throws SQLException {
        Timestamp time = row.getTimestamp(column);
        return time == null ? null : time.toInstant();
    }

    /** A reaped event as the repository returns it. */
    private record OwnReaped(
            long getId, @Nullable Long getWorkspaceId, String getSubject, int getAttempt, ProviderEventState getState)
            implements ReapedRow {}

    /** The backlog of one provider and state as the repository returns it. */
    private record OwnBacklog(
            String getProvider,
            ProviderEventState getState,
            long getEvents,
            long getOldestDueSeconds,
            long getOldestLockWaitSeconds,
            long getNewestFailedEpochSeconds)
            implements BacklogRow {}

    /** A claimed event as the repository returns it. */
    @SuppressWarnings("ArrayRecordComponent") // The payload is the bytes as received.
    private record OwnClaim(
            String getProvider,
            long getId,
            @Nullable Long getWorkspaceId,
            @Nullable String getHandlerKey,
            Instant getAvailableAt,
            String getSubject,
            String getHeaders,
            byte[] getPayload,
            Instant getReceivedAt,
            @Nullable Instant getTransientSince,
            int getAttempt,
            int getFailures,
            int getLeaseEpoch)
            implements ClaimedRow {
        OwnClaim(ResultSet row) throws SQLException {
            this(
                    row.getString("provider"),
                    row.getLong("id"),
                    row.getObject("workspaceId", Long.class),
                    row.getString("handlerKey"),
                    Objects.requireNonNull(instant(row, "availableAt")),
                    row.getString("subject"),
                    row.getString("headers"),
                    row.getBytes("payload"),
                    Objects.requireNonNull(instant(row, "receivedAt")),
                    instant(row, "transientSince"),
                    row.getInt("attempt"),
                    row.getInt("failures"),
                    row.getInt("leaseEpoch"));
        }
    }
}
