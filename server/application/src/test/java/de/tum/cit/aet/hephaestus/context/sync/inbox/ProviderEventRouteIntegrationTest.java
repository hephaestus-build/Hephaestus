package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.TestTool;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.GaugeFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

class ProviderEventRouteIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ProviderEventRepository events;

    @Autowired
    private ApplicationContext context;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private WorkspaceRepository workspaces;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
    }

    private static EventHandler handler(String event) {
        EventHandler handler = mock();
        when(handler.tool()).thenReturn("github");
        when(handler.eventName()).thenReturn("installation." + event);
        when(handler.isEnabled()).thenReturn(true);
        when(handler.handle(any(), any())).thenReturn(new EventHandler.Answer.Done());
        return handler;
    }

    private InboxServer server(EventHandler... handlers) {
        return server(List.of(), handlers);
    }

    private InboxServer server(List<ProviderEventProof> proofs, EventHandler... handlers) {
        return new InboxServer(context, ProviderEventConsumerPropertiesFixture.defaults(), proofs, handlers);
    }

    private long accept(InboxServer server, String subject) {
        return accept(server, null, subject);
    }

    private long accept(InboxServer server, @Nullable Long workspace, String subject) {
        assertThat(server.resolver.dispatch(subject)).isPresent();
        return StoredEventHandling.stored(server.store, jdbc, workspace, subject);
    }

    @Test
    void leavesAnAcceptedRouteForTheServerThatKnowsIt() {
        var existing = handler("installation");
        var added = handler("installation_repositories");
        try (var writer = server(existing, added);
                var older = server(existing)) {
            long id = accept(writer, "github.?.?.installation_repositories");
            boolean claimed = older.runOnce();
            assertThat(fixtureRows.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, id))
                    .isEqualTo("QUEUED");
            assertThat(claimed).isFalse();
            assertThat(fixtureRows.queryForObject("SELECT attempt FROM provider_event WHERE id = ?", Integer.class, id))
                    .isZero();
            assertThat(writer.runOnce()).isTrue();
            assertThat(fixtureRows.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, id))
                    .isEqualTo("DONE");
            verify(added).handle(any(), any());
            verifyNoInteractions(writer.publisher);
            verify(existing, never()).handle(any(), any());
        }
    }

    @UnboundEntryPoint
    @Test
    void resolvesOldRowsWithoutSpendingTheirRetryWindowOrBlockingOtherWorkspaces() {
        var existing = handler("installation");
        var added = handler("installation_repositories");
        var first = fixtureSql.read(jdbc -> workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("first")));
        var second = fixtureSql.read(jdbc -> workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("second")));
        try (var writer = server(existing, added);
                var older = server(existing)) {
            long id = accept(writer, first.getId(), "github.?.?.installation_repositories");
            long other = accept(writer, second.getId(), "github.?.?.installation");
            fixtureRows.update("""
                    UPDATE provider_event SET handler_key = NULL, received_at = now() - interval '20 minutes',
                        available_at = now() - interval '10 minutes',
                        transient_since = now() - interval '1 hour', attempt = 4, failures = 1 WHERE id = ?
                    """, id);
            var before = fixtureRows.queryForMap("""
                    SELECT state, attempt, failures, available_at, transient_since FROM provider_event WHERE id = ?
                    """, id);
            assertThat(older.runOnce()).isTrue();
            assertThat(fixtureRows.queryForMap("""
                    SELECT state, attempt, failures, available_at, transient_since FROM provider_event WHERE id = ?
                    """, id)).isEqualTo(before);
            assertThat(fixtureRows.queryForObject(
                            "SELECT handler_key FROM provider_event WHERE id = ?", String.class, id))
                    .isEqualTo(new EventTypeKey(
                                    IntegrationKind.fromName(added.tool().toUpperCase(Locale.ROOT)), added.eventName())
                            .handlerKey());
            assertThat(fixtureRows.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, other))
                    .isEqualTo("DONE");
            var gauges = new StoredGauges(older.meters, Clock.systemUTC(), GaugeFixtures.organizations());
            new ProviderEventBacklogSampler(
                    events, gauges, TestTool.tools(), StoredEventHandling.organizations(fixtureSql.first()));
            gauges.sample();
            assertThat(older.meters
                            .get("integration.inbox.oldest.due.seconds")
                            .tag("provider", "github")
                            .gauge()
                            .value())
                    .isGreaterThanOrEqualTo(1200);
            assertThat(writer.runOnce()).isTrue();
            verify(existing).handle(any(), any());
            verify(added).handle(any(), any());
        }
    }

    @Test
    void leavesANewerSubjectForItsParserWithoutBlockingOtherScopes() {
        var existing = handler("installation");
        var first = fixtureSql.read(jdbc -> workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("first")));
        var second = fixtureSql.read(jdbc -> workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("second")));
        try (var server = server(existing)) {
            long unknown = accept(server, first.getId(), "github.?.?.installation");
            fixtureRows.update("UPDATE provider_event SET subject = 'github.next' WHERE id = ?", unknown);
            long ready = accept(server, second.getId(), "github.?.?.installation");
            assertThat(server.runOnce()).isTrue();
            assertThat(fixtureRows.queryForObject(
                            "SELECT state FROM provider_event WHERE id = ? AND attempt = 0", String.class, unknown))
                    .isEqualTo("QUEUED");
            assertThat(fixtureRows.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, ready))
                    .isEqualTo("DONE");
        }
    }

    @Test
    void resumesBeyondABatchOfNewerSubjectsWithTheSameDueTime() {
        try (var server = server(handler("installation"))) {
            fixtureRows.update("""
                    INSERT INTO provider_event
                      (provider, subject, handler_key, scope_key, delivery_key, payload, state, attempt, failures, lease_epoch, available_at)
                    SELECT 'github', 'github.next', 'GITHUB/installation.installation', 'new-' || n,
                           'next-' || n, '{}'::bytea, 'QUEUED', 0, 0, 0, TIMESTAMPTZ '2020-01-01 00:00:00Z'
                    FROM generate_series(1, 17) n
                    """);
            long ready = accept(server, "github.?.?.installation");
            assertThat(server.runOnce()).isFalse();
            assertThat(fixtureRows.queryForObject(
                            "SELECT count(*) FROM provider_event WHERE lease_epoch = 1", Integer.class))
                    .isEqualTo(16);
            assertThat(server.runOnce()).isTrue();
            assertThat(fixtureRows.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, ready))
                    .isEqualTo("DONE");
            assertThat(fixtureRows.queryForObject(
                            "SELECT count(*) FROM provider_event WHERE state = 'QUEUED' AND attempt = 0",
                            Integer.class))
                    .isEqualTo(17);
        }
    }

    @Test
    void capturesAnOldSubjectThatNoLongerParsesForReplay() {
        try (var server = server(handler("installation"))) {
            long id = accept(server, "github.?.?.installation");
            fixtureRows.update(
                    "UPDATE provider_event SET handler_key = NULL, subject = 'github.invalid' WHERE id = ?", id);
            assertThat(server.runOnce()).isTrue();
            assertThat(fixtureRows.queryForObject(
                            "SELECT error_class FROM provider_event WHERE id = ? AND state = 'DEAD'", String.class, id))
                    .endsWith("UnparseableEventSubjectException");
            assertThat(server.meters
                            .get("integration.inbox.failed.events")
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
        try (var server = server(existing)) {
            long id = accept(server, "github.?.?.installation");
            when(existing.isEnabled()).thenReturn(true, false);
            assertThat(server.runOnce()).isTrue();
            assertThat(fixtureRows.queryForObject(
                            "SELECT state FROM provider_event WHERE id = ? AND attempt = 0", String.class, id))
                    .isEqualTo("QUEUED");
            assertThat(server.runOnce()).isFalse();
            verify(existing, never()).handle(any(), any());
        }
    }

    @UnboundEntryPoint
    @Test
    void shouldReportOnlyCompletedWorkspaceEventsEvenWhenTheReaderFails() {
        var workspace =
                fixtureSql.read(jdbc -> workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("event-notice")));
        var existing = handler("installation");
        String subject = "github.?.?.installation";
        try (var server = server(existing)) {
            long id = accept(server, workspace.getId(), subject);
            var expected = new Event.Processed(workspace.getId(), "github", "installation.installation", null);
            doAnswer(call -> {
                        assertThat(fixtureRows.queryForObject(
                                        "SELECT state FROM provider_event WHERE id = ?", String.class, id))
                                .isEqualTo("DONE");
                        throw new IllegalStateException("reader failed");
                    })
                    .when(server.publisher)
                    .publishEvent(expected);
            server.consumer.handle(StoredEventHandling.claim(server.store, server.resolver, Duration.ofMinutes(2))
                    .orElseThrow());

            when(existing.handle(any(), any())).thenReturn(new EventHandler.Answer.Skipped());
            long skipped = accept(server, workspace.getId(), subject);
            assertThat(server.runOnce()).isTrue();
            verify(server.publisher).publishEvent(expected);
            assertThat(fixtureRows.queryForList(
                            "SELECT state FROM provider_event WHERE id IN (?, ?)", String.class, id, skipped))
                    .containsExactly("DONE", "DONE");
        }
    }

    @Test
    void recordsRefusedAdmissionAsASkip() {
        var existing = handler("installation");
        var admission = mock(ProviderEventProof.class);
        when(admission.owns("github.?.?.installation")).thenReturn(true);
        try (var server = server(List.of(admission), existing)) {
            long id = accept(server, "github.?.?.installation");
            assertThat(server.runOnce()).isTrue();
            assertThat(fixtureRows.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, id))
                    .isEqualTo("DONE");
            assertThat(server.consumer.lastHandledAt()).isNull();
            assertThat(server.meters
                            .get("integration.event.process.duration")
                            .tag("outcome", "skipped")
                            .timer()
                            .count())
                    .isOne();
            assertThat(server.meters
                            .find("integration.event.process.duration")
                            .tag("outcome", "completed")
                            .timer())
                    .isNull();
            verify(existing, never()).handle(any(), any());
        }
    }

    @Test
    void findsTheNextSupportedScopeBehindAnUnknownRoute() {
        var existing = handler("installation");
        try (var server = server(existing)) {
            fixtureRows.update("""
                    INSERT INTO provider_event
                      (provider, subject, handler_key, scope_key, delivery_key, payload, state, attempt, failures, lease_epoch)
                    SELECT 'github', 'github.fixture.repo' || n || '.future', 'GITHUB/repository.future',
                           'scope-' || n, 'event-' || n, '{}'::bytea, 'QUEUED', 0, 0, 0 FROM generate_series(1, 3000) n
                    """);
            long id = accept(server, "github.?.?.installation");
            // Only the owner of a table can tell the planner its size. PostgreSQL ignores ANALYZE from another role.
            PostgreSQLTestContainer.ownerJdbc().execute("ANALYZE provider_event");
            var plan = StoredEventHandling.explainClaim(
                    jdbc,
                    List.of("github"),
                    List.of(new EventTypeKey(
                                    IntegrationKind.fromName(existing.tool().toUpperCase(Locale.ROOT)),
                                    existing.eventName())
                            .handlerKey()),
                    Duration.ofMinutes(2),
                    false);
            LoggerFactory.getLogger(getClass()).info("Claim behind unsupported events\n{}", String.join("\n", plan));
            assertThat(fixtureRows.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, id))
                    .isEqualTo("LEASED");
            assertThat(fixtureRows.queryForObject(
                            "SELECT count(*) FROM provider_event WHERE state = 'QUEUED' AND attempt = 0",
                            Integer.class))
                    .isEqualTo(3000);
        }
    }
}
