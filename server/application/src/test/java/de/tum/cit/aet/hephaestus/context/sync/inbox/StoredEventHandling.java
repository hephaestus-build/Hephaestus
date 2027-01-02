package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import org.aopalliance.intercept.MethodInterceptor;
import org.jspecify.annotations.Nullable;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.ClassUtils;
import tools.jackson.databind.ObjectMapper;

/** Stores one event for a workspace and claims until the consumer has handled it, as the claimers would. */
public final class StoredEventHandling {
    static OrganizationJobs organizations() {
        var jobs = mock(OrganizationJobs.class);
        OrganizationContext.current()
                .ifPresent(org -> lenient().when(jobs.active()).thenReturn(List.of(org)));
        return jobs;
    }

    /** For a test without an organization of its own, whose sampler or claimers choose this one. */
    static OrganizationJobs organizations(OrganizationContext organization) {
        var jobs = mock(OrganizationJobs.class);
        lenient().when(jobs.active()).thenReturn(List.of(organization));
        return jobs;
    }

    private static final byte[] EMPTY = "{}".getBytes(StandardCharsets.UTF_8);

    private StoredEventHandling() {}

    /**
     * The same service as the consumer calls it: in the workspace that the first argument names, or of the
     * event that it names. A call that already has a workspace keeps it. Never pass the result to the code under test.
     */
    @SuppressWarnings("unchecked") // The proxy has the class of the service.
    public static <T> T asConsumer(T service) {
        var proxy = new ProxyFactory(service);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice((MethodInterceptor) call -> {
            if (call.getArguments().length == 0
                    || OrganizationJobs.currentWorkspace().isPresent()) return call.proceed();
            var workspace = switch (call.getArguments()[0]) {
                case ProviderEventStore.Claimed claimed -> claimed.workspaceId();
                case Long id when named(call.getMethod(), service).equals("workspaceId") -> id;
                case Long event -> workspaceOf(event);
                default -> null;
            };
            return workspace == null
                    ? call.proceed()
                    : InboxOwners.scope(workspace).call(call::proceed);
        });
        return (T) proxy.getProxy();
    }

    /** The name of the first parameter. The proxy of a repository has the names only in its interface. */
    private static String named(Method method, Object service) {
        return ClassUtils.getInterfaceMethodIfPossible(method, service.getClass())
                .getParameters()[0]
                .getName();
    }

    private static @Nullable Long workspaceOf(long event) {
        return PostgreSQLTestContainer.ownerJdbc()
                .queryForList("SELECT workspace_id FROM provider_event WHERE id = ?", Long.class, event)
                .stream()
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    /** A handler of {@code key} that does the {@code work} of a test. */
    static EventHandler handler(EventTypeKey key, Consumer<EventSteps> work) {
        return handler(key, (event, attempt) -> work.accept(attempt));
    }

    static EventHandler handler(EventTypeKey key, BiConsumer<Event, EventSteps> work) {
        return new EventHandler() {
            @Override
            public String tool() {
                return key.kind().path();
            }

            @Override
            public String eventName() {
                return key.eventType();
            }

            @Override
            public Answer handle(Event delivery, EventSteps attempt) {
                work.accept(delivery, attempt);
                return new Answer.Done();
            }
        };
    }

    /** Runs the real dispatch for a consumer with an in-memory store. */
    static ProviderEventDispatch dispatchFor(ProviderEventStore store) {
        return new ProviderEventDispatch(
                store, new PassThroughTransactionTemplate(), ProviderEventConsumerPropertiesFixture.defaults());
    }

    /** Dispatches a delivery without recording its steps or settling a row. */
    public static void dispatchWithoutStore(
            EventHandler handler, ProviderEvent event, TransactionTemplate transactions) {
        // An unstored delivery has no real row that the handler can refer to or erase.
        long eventId = -1;
        var store = mock(ProviderEventStore.class);
        lenient().when(store.claimStep(eq(eventId), eq(1), anyString())).thenReturn(true);
        var inbox = new ProviderEventDispatch(store, transactions, ProviderEventConsumerPropertiesFixture.defaults());
        dispatch(inbox, eventId, 1, event, handler);
    }

    /** Does {@code work} as the handling of a {@link #leased} event. Returns whether it erased that event. */
    public static boolean dispatch(
            ProviderEventDispatch inbox, long id, int leaseEpoch, Instant receivedAt, Consumer<EventSteps> work) {
        // The claimer reads the workspace of the event with its row.
        var workspace = PostgreSQLTestContainer.ownerJdbc()
                .queryForList("SELECT workspace_id FROM provider_event WHERE id = ?", Long.class, id)
                .getFirst();
        var event = new ProviderEvent("test.event", ProviderEvents.details(), EMPTY, receivedAt);
        return dispatch(
                inbox,
                new ProviderEventStore.Claimed(id, workspace, event, 1, 0, leaseEpoch, null),
                handler(new EventTypeKey(IntegrationKind.GITHUB, "test"), work));
    }

    /** Handles {@code event} as the one that a {@link #leased} row holds. */
    public static boolean dispatch(
            ProviderEventDispatch inbox, long id, int leaseEpoch, ProviderEvent event, EventHandler handler) {
        return dispatch(
                inbox,
                new ProviderEventStore.Claimed(
                        id, OrganizationJobs.currentWorkspace().orElse(null), event, 1, 0, leaseEpoch, null),
                handler);
    }

    public static boolean dispatch(
            ProviderEventDispatch inbox, ProviderEventStore.Claimed claimed, EventHandler handler) {
        return dispatch(inbox, claimed, handler, null);
    }

    public static boolean dispatch(
            ProviderEventDispatch inbox,
            ProviderEventStore.Claimed claimed,
            EventHandler handler,
            Event.@Nullable Connection connection) {
        return InboxOwners.scope(claimed.workspaceId())
                .call(() -> inbox.dispatch(claimed, handler, connection).erased());
    }

    /** Dispatches a leased delivery with the application's mapper and write transactions. */
    public static boolean dispatch(
            ProviderEventDispatch inbox,
            ProviderEventStore.Claimed claimed,
            EventHandler handler,
            ObjectMapper mapper,
            TransactionTemplate transactions) {
        TestEventAttempt.configure(handler, transactions, mapper);
        return dispatch(inbox, claimed, handler);
    }

    /** As {@link #dispatch}. Returns why the message of the event got no answer, or null. */
    public static @Nullable Unanswered unanswered(
            ProviderEventDispatch inbox,
            ProviderEventStore.Claimed claimed,
            EventHandler handler,
            ObjectMapper mapper,
            TransactionTemplate transactions) {
        TestEventAttempt.configure(handler, transactions, mapper);
        return inbox.dispatch(claimed, handler, null).unanswered();
    }

    public static boolean dispatch(
            ProviderEventDispatch inbox,
            ProviderEventStore.Claimed claimed,
            EventHandler handler,
            Event.Connection connection,
            ObjectMapper mapper,
            TransactionTemplate transactions) {
        TestEventAttempt.configure(handler, transactions, mapper);
        return dispatch(inbox, claimed, handler, connection);
    }

    /** Registers test handlers after wiring those constructed outside Spring. */
    public static ProviderEventHandlerRegistry registry(
            ObjectMapper mapper, TransactionTemplate transactions, EventHandler... handlers) {
        for (EventHandler handler : handlers) {
            TestEventAttempt.configure(handler, transactions, mapper);
        }
        return new ProviderEventHandlerRegistry(List.of(handlers));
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
                                .addValue("providers", new SqlArrayValue("text", providers.toArray()))
                                .addValue("fullProvider", "")
                                .addValue("allowance", 2)
                                .addValue("relax", relax)
                                .addValue("served", "{}")
                                .addValue("keys", new SqlArrayValue("text", keys.toArray()))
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
        var provider = IntegrationKind.fromName(
                subject.substring(0, subject.indexOf('.')).toUpperCase(Locale.ROOT));
        store.store(List.of(new InboxArrivals.Arrival(
                workspaceId, provider, subject, delivery, false, ProviderEvents.details(), EMPTY)));
        Long id = InboxOwners.scope(workspaceId)
                .call(() -> jdbc.queryForObject(
                        "SELECT id FROM provider_event WHERE workspace_id IS NOT DISTINCT FROM CAST(? AS bigint) AND delivery_key = ?",
                        Long.class,
                        workspaceId,
                        delivery));
        if (id == null) throw new IllegalStateException("The event was not stored");
        return id;
    }

    /** A synthetic lease for tests that invoke the dispatch boundary directly. */
    public static long leased(ProviderEventStore store, JdbcTemplate jdbc, @Nullable Long workspaceId, String subject) {
        long id = stored(store, jdbc, workspaceId, subject);
        InboxOwners.scope(workspaceId)
                .run(() -> jdbc.update(
                        "UPDATE provider_event SET state='LEASED', lease_epoch=1, leased_until=clock_timestamp()+interval '5 minutes' WHERE workspace_id IS NOT DISTINCT FROM CAST(? AS bigint) AND id=?",
                        workspaceId,
                        id));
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
        var provider = IntegrationKind.fromName(
                subject.substring(0, subject.indexOf('.')).toUpperCase(Locale.ROOT));
        store.store(List.of(new InboxArrivals.Arrival(
                workspaceId, provider, subject, delivery, false, ProviderEvents.details(), payload)));
        for (int attempt = 0; attempt < 100; attempt++) {
            String state = InboxOwners.scope(workspaceId)
                    .call(() -> jdbc.queryForObject(
                            "SELECT state FROM provider_event WHERE workspace_id IS NOT DISTINCT FROM CAST(? AS bigint) AND delivery_key = ?",
                            String.class,
                            workspaceId,
                            delivery));
            if (!"QUEUED".equals(state) || !consumer.claimAndHandle()) {
                return InboxOwners.scope(workspaceId)
                        .call(() -> Objects.requireNonNull(jdbc.queryForObject(
                                "SELECT state FROM provider_event WHERE workspace_id IS NOT DISTINCT FROM CAST(? AS bigint) AND delivery_key = ?",
                                String.class,
                                workspaceId,
                                delivery)));
            }
        }
        throw new IllegalStateException("The event was not handled");
    }

    /** Check the scopes of the real claimers in order, and stop after one delivery. The handler selects its workspace. */
    public static boolean claimOne(ProviderEventConsumer consumer, OrganizationJobs organizations) {
        if (OrganizationJobs.currentWorkspace().isPresent())
            throw new IllegalStateException("Start the inbox without a workspace");
        for (var organization : organizations.active()) {
            if (organization.bind().call(consumer::claimAndHandle)) return true;
        }
        return false;
    }

    /** Starts two claimer threads, as a server runs them, for a test that receives over HTTP. The caller stops them. */
    public static ProviderEventClaimers runningClaimers(
            ProviderEventConsumer consumer, ProviderEventNotifications notifications) {
        var claimers = new ProviderEventClaimers(
                consumer,
                notifications,
                ProviderEventConsumerPropertiesFixture.defaults(),
                StoredEventHandling.organizations());
        claimers.start();
        return claimers;
    }
}
