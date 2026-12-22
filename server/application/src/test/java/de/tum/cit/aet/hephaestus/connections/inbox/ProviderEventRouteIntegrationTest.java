package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.connections.api.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.provider.IntegrationMessageHandler;
import de.tum.cit.aet.hephaestus.connections.provider.ProcessedEvents;
import de.tum.cit.aet.hephaestus.connections.provider.RouteAdmission;
import de.tum.cit.aet.hephaestus.connections.scm.github.GitHubSubjectParser;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.ObjectMapper;

class ProviderEventRouteIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ProviderEventRepository events;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private PersonDataCopyFence copyFence;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private ProviderEventDispatch inbox;

    @Autowired
    private EventTraceContext traceContext;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Clock clock;

    @Autowired
    private WorkspaceRepository workspaces;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
    }

    private static IntegrationMessageHandler handler(String event) {
        var handler = mock(IntegrationMessageHandler.class);
        when(handler.key()).thenReturn(new EventTypeKey(IntegrationKind.GITHUB, "installation." + event));
        when(handler.isEnabled()).thenReturn(true);
        return handler;
    }

    private final class Server implements AutoCloseable {
        private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
        private final IntegrationMessageDispatcher dispatcher;
        private final ProviderEventStore store;
        private final ProviderEventConsumer consumer;

        Server(IntegrationMessageHandler... handlers) {
            this(List.of(), handlers);
        }

        Server(List<RouteAdmission> admissions, IntegrationMessageHandler... handlers) {
            var subjects = new ProviderEventSubjects(List.of(new GitHubSubjectParser()));
            dispatcher = new IntegrationMessageDispatcher(
                    new IntegrationMessageHandlerRegistry(List.of(handlers)), subjects);
            var notifications = new ProviderEventNotifications(null);
            var target = new ProviderEventStore(events, mapper, notifications, copyFence, subjects, List.of());
            store = (ProviderEventStore) context.getAutowireCapableBeanFactory()
                    .initializeBean(target, "routeStore" + System.identityHashCode(target));
            var properties = ProviderEventConsumerPropertiesFixture.defaults();
            consumer = new ProviderEventConsumer(
                    store,
                    dispatcher,
                    admissions,
                    inbox,
                    new IntegrationPoisonHandler(properties, meters, store, clock),
                    traceContext,
                    new IntegrationMessageMeters(meters, clock),
                    mock(ProcessedEvents.class),
                    notifications,
                    properties,
                    mock(ApplicationEventPublisher.class),
                    clock);
        }

        long accept(String subject) {
            return accept(null, subject);
        }

        long accept(@Nullable Long workspace, String subject) {
            assertThat(dispatcher.dispatch(subject)).isPresent();
            return StoredEventHandling.stored(store, jdbc, workspace, subject);
        }

        boolean runOnce() {
            return consumer.claimAndHandle();
        }

        @Override
        public void close() {
            consumer.close();
            meters.close();
        }
    }

    @Test
    void leavesAnAcceptedRouteForTheServerThatKnowsIt() {
        var existing = handler("installation");
        var added = handler("installation_repositories");
        try (var writer = new Server(existing, added);
                var older = new Server(existing)) {
            long id = writer.accept("github.?.?.installation_repositories");
            boolean claimed = older.runOnce();
            assertThat(jdbc.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, id))
                    .isEqualTo("QUEUED");
            assertThat(claimed).isFalse();
            assertThat(jdbc.queryForObject("SELECT attempt FROM provider_event WHERE id = ?", Integer.class, id))
                    .isZero();
            assertThat(writer.runOnce()).isTrue();
            assertThat(jdbc.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, id))
                    .isEqualTo("DONE");
            verify(added).onMessage(any());
            verify(existing, never()).onMessage(any());
        }
    }

    @Test
    void resolvesOldRowsWithoutSpendingTheirRetryWindowOrBlockingOtherWorkspaces() {
        var existing = handler("installation");
        var added = handler("installation_repositories");
        var first = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("first"));
        var second = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("second"));
        try (var writer = new Server(existing, added);
                var older = new Server(existing)) {
            long id = writer.accept(first.getId(), "github.?.?.installation_repositories");
            long other = writer.accept(second.getId(), "github.?.?.installation");
            jdbc.update("""
                    UPDATE provider_event SET handler_key = NULL, received_at = now() - interval '20 minutes',
                        available_at = now() - interval '10 minutes',
                        transient_since = now() - interval '1 hour', attempt = 4, failures = 1 WHERE id = ?
                    """, id);
            var before = jdbc.queryForMap("""
                    SELECT state, attempt, failures, available_at, transient_since FROM provider_event WHERE id = ?
                    """, id);
            assertThat(older.runOnce()).isTrue();
            assertThat(jdbc.queryForMap("""
                    SELECT state, attempt, failures, available_at, transient_since FROM provider_event WHERE id = ?
                    """, id)).isEqualTo(before);
            assertThat(jdbc.queryForObject("SELECT handler_key FROM provider_event WHERE id = ?", String.class, id))
                    .isEqualTo(added.key().handlerKey());
            assertThat(jdbc.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, other))
                    .isEqualTo("DONE");
            new ProviderEventBacklogSampler(events, older.meters).sample();
            assertThat(older.meters
                            .get("integration.consumer.oldest.due.seconds")
                            .tag("provider", "github")
                            .gauge()
                            .value())
                    .isGreaterThanOrEqualTo(1200);
            assertThat(writer.runOnce()).isTrue();
            verify(existing).onMessage(any());
            verify(added).onMessage(any());
        }
    }

    @Test
    void leavesANewerSubjectForItsParserWithoutBlockingOtherScopes() {
        var existing = handler("installation");
        var first = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("first"));
        var second = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("second"));
        try (var server = new Server(existing)) {
            long unknown = server.accept(first.getId(), "github.?.?.installation");
            jdbc.update("UPDATE provider_event SET subject = 'github.next' WHERE id = ?", unknown);
            long ready = server.accept(second.getId(), "github.?.?.installation");
            assertThat(server.runOnce()).isTrue();
            assertThat(jdbc.queryForObject(
                            "SELECT state FROM provider_event WHERE id = ? AND attempt = 0", String.class, unknown))
                    .isEqualTo("QUEUED");
            assertThat(jdbc.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, ready))
                    .isEqualTo("DONE");
        }
    }

    @Test
    void resumesBeyondABatchOfNewerSubjectsWithTheSameDueTime() {
        try (var server = new Server(handler("installation"))) {
            jdbc.update("""
                    INSERT INTO provider_event
                      (provider, subject, handler_key, scope_key, delivery_key, payload, state, attempt, failures, lease_epoch, available_at)
                    SELECT 'github', 'github.next', 'GITHUB/installation.installation', 'new-' || n,
                           'next-' || n, '{}'::bytea, 'QUEUED', 0, 0, 0, TIMESTAMPTZ '2020-01-01 00:00:00Z'
                    FROM generate_series(1, 17) n
                    """);
            long ready = server.accept("github.?.?.installation");
            assertThat(server.runOnce()).isFalse();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM provider_event WHERE lease_epoch = 1", Integer.class))
                    .isEqualTo(16);
            assertThat(server.runOnce()).isTrue();
            assertThat(jdbc.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, ready))
                    .isEqualTo("DONE");
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM provider_event WHERE state = 'QUEUED' AND attempt = 0",
                            Integer.class))
                    .isEqualTo(17);
        }
    }

    @Test
    void capturesAnOldSubjectThatNoLongerParsesForReplay() {
        try (var server = new Server(handler("installation"))) {
            long id = server.accept("github.?.?.installation");
            jdbc.update("UPDATE provider_event SET handler_key = NULL, subject = 'github.invalid' WHERE id = ?", id);
            assertThat(server.runOnce()).isTrue();
            assertThat(jdbc.queryForObject(
                            "SELECT error_class FROM provider_event WHERE id = ? AND state = 'DEAD'", String.class, id))
                    .endsWith("UnparseableEventSubjectException");
            assertThat(server.meters
                            .get("integration.consumer.poison")
                            .tag("kind", "github")
                            .counter()
                            .count())
                    .isOne();
            assertThat(server.runOnce()).isFalse();
        }
    }

    @Test
    void givesBackAnEventIfTheHandlerIsDisabledAfterTheClaim() {
        var existing = handler("installation");
        try (var server = new Server(existing)) {
            long id = server.accept("github.?.?.installation");
            when(existing.isEnabled()).thenReturn(true, false);
            assertThat(server.runOnce()).isTrue();
            assertThat(jdbc.queryForObject(
                            "SELECT state FROM provider_event WHERE id = ? AND attempt = 0", String.class, id))
                    .isEqualTo("QUEUED");
            assertThat(server.runOnce()).isFalse();
            verify(existing, never()).onMessage(any());
        }
    }

    @Test
    void recordsRefusedAdmissionAsASkip() {
        var existing = handler("installation");
        var admission = mock(RouteAdmission.class);
        when(admission.owns("github.?.?.installation")).thenReturn(true);
        try (var server = new Server(List.of(admission), existing)) {
            long id = server.accept("github.?.?.installation");
            assertThat(server.runOnce()).isTrue();
            assertThat(jdbc.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, id))
                    .isEqualTo("DONE");
            assertThat(server.consumer.lastHandledAt()).isNull();
            assertThat(server.meters
                            .get("integration.message.process.duration")
                            .tag("outcome", "skipped")
                            .timer()
                            .count())
                    .isOne();
            assertThat(server.meters
                            .find("integration.message.process.duration")
                            .tag("outcome", "completed")
                            .timer())
                    .isNull();
            verify(existing, never()).onMessage(any());
        }
    }

    @Test
    void findsTheNextSupportedScopeBehindAnUnknownRoute() {
        var existing = handler("installation");
        try (var server = new Server(existing)) {
            jdbc.update("""
                    INSERT INTO provider_event
                      (provider, subject, handler_key, scope_key, delivery_key, payload, state, attempt, failures, lease_epoch)
                    SELECT 'github', 'github.fixture.repo' || n || '.future', 'GITHUB/repository.future',
                           'scope-' || n, 'event-' || n, '{}'::bytea, 'QUEUED', 0, 0, 0 FROM generate_series(1, 3000) n
                    """);
            long id = server.accept("github.?.?.installation");
            jdbc.execute("ANALYZE provider_event");
            var plan = new NamedParameterJdbcTemplate(jdbc)
                    .queryForList(
                            "EXPLAIN (ANALYZE, BUFFERS) " + StoredEventHandling.claimSql(),
                            Map.of(
                                    "providers",
                                    List.of("github"),
                                    "leaseSeconds",
                                    120,
                                    "keys",
                                    List.of(existing.key().handlerKey()),
                                    "skipped",
                                    "{}",
                                    "afterTime",
                                    Timestamp.from(Instant.EPOCH),
                                    "afterId",
                                    0L,
                                    "served",
                                    "{}",
                                    "allowance",
                                    2,
                                    "relax",
                                    false,
                                    "fullProvider",
                                    ""),
                            String.class);
            LoggerFactory.getLogger(getClass()).info("Claim behind unsupported events\n{}", String.join("\n", plan));
            assertThat(jdbc.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, id))
                    .isEqualTo("LEASED");
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM provider_event WHERE state = 'QUEUED' AND attempt = 0",
                            Integer.class))
                    .isEqualTo(3000);
        }
    }
}
