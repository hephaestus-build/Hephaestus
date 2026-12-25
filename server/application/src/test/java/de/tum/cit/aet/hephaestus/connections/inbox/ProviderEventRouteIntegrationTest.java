package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

@ResourceLock(OwnInbox.INSTALLATION_EVENTS)
class ProviderEventRouteIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ApplicationContext context;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    /** The servers claim the events of this test alone. */
    private OwnInbox inbox;

    @BeforeEach
    void openInbox() {
        OwnInbox.forgetInstallationEvents(jdbc);
        inbox = new OwnInbox(context);
    }

    @AfterEach
    void closeInbox() {
        inbox.close();
    }

    private long workspace(String name) {
        Long id = workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.name(name)))
                .getId();
        inbox.ownWorkspace(id);
        return Objects.requireNonNull(id);
    }

    private static ProviderEventHandler<?> handler(String event) {
        ProviderEventHandler<?> handler = mock();
        when(handler.key()).thenReturn(new EventTypeKey(IntegrationKind.GITHUB, "installation." + event));
        when(handler.isEnabled()).thenReturn(true);
        doReturn(JsonNode.class).when(handler).payloadType();
        return handler;
    }

    private InboxServer server(ProviderEventHandler<?>... handlers) {
        return server(List.of(), handlers);
    }

    private InboxServer server(List<ProviderEventInterceptor> interceptors, ProviderEventHandler<?>... handlers) {
        return new InboxServer(
                context, inbox, ProviderEventConsumerPropertiesFixture.defaults(), interceptors, handlers);
    }

    private long accept(InboxServer server, String subject) {
        return accept(server, null, subject);
    }

    private long accept(InboxServer server, @Nullable Long workspace, String subject) {
        assertThat(server.resolver.dispatch(subject)).isPresent();
        long id = StoredEventHandling.stored(server.store, jdbc, workspace, subject);
        inbox.ownDelivery(Objects.requireNonNull(
                jdbc.queryForObject("SELECT delivery_key FROM provider_event WHERE id = ?", String.class, id)));
        return id;
    }

    @Test
    void leavesAnAcceptedRouteForTheServerThatKnowsIt() {
        var existing = handler("installation");
        var added = handler("installation_repositories");
        try (var writer = server(existing, added);
                var older = server(existing)) {
            long id = accept(writer, "github.?.?.installation_repositories");
            boolean claimed = older.runOnce();
            assertThat(jdbc.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, id))
                    .isEqualTo("QUEUED");
            assertThat(claimed).isFalse();
            assertThat(jdbc.queryForObject("SELECT attempt FROM provider_event WHERE id = ?", Integer.class, id))
                    .isZero();
            assertThat(writer.runOnce()).isTrue();
            assertThat(jdbc.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, id))
                    .isEqualTo("DONE");
            verify(added).handle(any(), any());
            verify(existing, never()).handle(any(), any());
        }
    }

    @Test
    void resolvesOldRowsWithoutSpendingTheirRetryWindowOrBlockingOtherWorkspaces() {
        var existing = handler("installation");
        var added = handler("installation_repositories");
        long first = workspace("first");
        long second = workspace("second");
        try (var writer = server(existing, added);
                var older = server(existing)) {
            long id = accept(writer, first, "github.?.?.installation_repositories");
            long other = accept(writer, second, "github.?.?.installation");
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
            var gauges = new StoredGauges(older.meters, Clock.systemUTC());
            new ProviderEventBacklogSampler(inbox.events(), gauges);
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
        long first = workspace("first");
        long second = workspace("second");
        try (var server = server(existing)) {
            long unknown = accept(server, first, "github.?.?.installation");
            jdbc.update("UPDATE provider_event SET subject = 'github.next' WHERE id = ?", unknown);
            long ready = accept(server, second, "github.?.?.installation");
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
        String next = Unique.name("next") + "-";
        for (int n = 1; n <= 17; n++) inbox.ownDelivery(next + n);
        try (var server = server(handler("installation"))) {
            jdbc.update("""
                    INSERT INTO provider_event
                      (provider, subject, handler_key, scope_key, delivery_key, payload, state, attempt, failures, lease_epoch, available_at)
                    SELECT 'github', 'github.next', 'GITHUB/installation.installation', ? || n,
                           ? || n, '{}'::bytea, 'QUEUED', 0, 0, 0, TIMESTAMPTZ '2020-01-01 00:00:00Z'
                    FROM generate_series(1, 17) n
                    """, next, next);
            long ready = accept(server, "github.?.?.installation");
            assertThat(server.runOnce()).isFalse();
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM provider_event WHERE lease_epoch = 1 AND delivery_key LIKE ?",
                            Integer.class,
                            next + "%"))
                    .isEqualTo(16);
            assertThat(server.runOnce()).isTrue();
            assertThat(jdbc.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, ready))
                    .isEqualTo("DONE");
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM provider_event WHERE state = 'QUEUED' AND attempt = 0 AND delivery_key LIKE ?",
                            Integer.class,
                            next + "%"))
                    .isEqualTo(17);
        }
    }

    @Test
    void capturesAnOldSubjectThatNoLongerParsesForReplay() {
        try (var server = server(handler("installation"))) {
            long id = accept(server, "github.?.?.installation");
            jdbc.update("UPDATE provider_event SET handler_key = NULL, subject = 'github.invalid' WHERE id = ?", id);
            assertThat(server.runOnce()).isTrue();
            assertThat(jdbc.queryForObject(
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
            assertThat(jdbc.queryForObject(
                            "SELECT state FROM provider_event WHERE id = ? AND attempt = 0", String.class, id))
                    .isEqualTo("QUEUED");
            assertThat(server.runOnce()).isFalse();
            verify(existing, never()).handle(any(), any());
        }
    }

    @Test
    void recordsRefusedAdmissionAsASkip() {
        var existing = handler("installation");
        var admission = mock(ProviderEventInterceptor.class);
        when(admission.owns("github.?.?.installation")).thenReturn(true);
        try (var server = server(List.of(admission), existing)) {
            long id = accept(server, "github.?.?.installation");
            assertThat(server.runOnce()).isTrue();
            assertThat(jdbc.queryForObject("SELECT state FROM provider_event WHERE id = ?", String.class, id))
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
}
