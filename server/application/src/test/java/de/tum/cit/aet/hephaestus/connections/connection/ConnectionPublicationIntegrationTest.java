package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.work.scm.github.sync.GitHubDataSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.sync.GitHubScopeSync;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.modulith.events.core.EventSerializer;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

/** Lose the first dispatch after the commit. The retry has only the row of the registry. */
class ConnectionPublicationIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ConnectionProvisioning provision;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private FailedEventPublications publications;

    @Autowired
    private EventSerializer serializer;

    @MockitoBean
    private GitHubDataSyncService github;

    @MockitoBean
    private GitHubScopeSync scope;

    @TestBean(name = "monitoringExecutor")
    private @Nullable Dispatch monitoringExecutor;

    static Dispatch monitoringExecutor() {
        return new Dispatch();
    }

    static class Dispatch implements AsyncTaskExecutor {
        private boolean stopped;

        @Override
        public void execute(Runnable task) {
            if (!stopped) task.run();
        }
    }

    @Test
    void shouldStoreTheFirstReadWithTheConnectionAndResumeItOnceAfterAStop() {
        String name = "first-" + UUID.randomUUID();
        long workspace = createWorkspace(name, name, name, AccountType.ORG, persistUser(name))
                .getId();
        var dispatch = Objects.requireNonNull(monitoringExecutor);
        dispatch.stopped = true;
        try {
            transactions.executeWithoutResult(tx -> {
                connect(workspace, name);
                assertThat(waiting(workspace)).hasSize(1);
                tx.setRollbackOnly();
            });
            assertThat(waiting(workspace)).isEmpty();
            assertThat(connections.findActive(workspace, IntegrationKind.GITHUB))
                    .isEmpty();
            transactions.executeWithoutResult(tx -> connect(workspace, name));
        } finally {
            dispatch.stopped = false;
        }
        var active = connections.findActive(workspace, IntegrationKind.GITHUB).orElseThrow();
        var id = Objects.requireNonNull(waiting(workspace).getFirst());
        var fact = serializer.deserialize(
                Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT serialized_event FROM event_publication WHERE id = ?", String.class, id)),
                ConnectionAccessRestoredEvent.class);
        assertThat(fact)
                .isEqualTo(new ConnectionAccessRestoredEvent(
                        active.getId(),
                        workspace,
                        IntegrationKind.GITHUB,
                        active.getLifecycleGeneration(),
                        true,
                        active.getActivatedAt()));
        assertThat(jobs(workspace)).isEmpty();

        // The registry marks an abandoned dispatch as failed before the redelivery job can select it.
        jdbc.update("""
                UPDATE event_publication SET status = 'FAILED', publication_date = now() - interval '1 day',
                    last_resubmission_date = now() - interval '1 day' WHERE id = ?
                """, id);
        publications.resubmit(ResubmissionOptions.defaults()
                .withMinAge(Duration.ZERO)
                .withFilter(row -> id.equals(row.getIdentifier())));
        assertThat(waiting(workspace)).isEmpty();
        assertThat(jobs(workspace)).containsExactly("INITIAL");
        transactions.executeWithoutResult(tx -> events.publishEvent(fact));
        assertThat(jobs(workspace)).containsExactly("INITIAL");
        verify(github).syncAllRepositories(eq(workspace), any());
    }

    @Test
    void shouldReadAGapOnceAndIgnoreALaterDeliveryFromBeforeTheReconnect() {
        String name = "gap-" + UUID.randomUUID();
        long workspace = createWorkspace(name, name, name, AccountType.ORG, persistUser(name))
                .getId();
        transactions.executeWithoutResult(tx -> connect(workspace, name));
        var active = connections.findActive(workspace, IntegrationKind.GITHUB).orElseThrow();
        var gap = active.accessRestored(false, Instant.now());
        transactions.executeWithoutResult(tx -> events.publishEvent(gap));
        transactions.executeWithoutResult(tx -> events.publishEvent(gap));
        assertThat(jobs(workspace)).containsExactly("INITIAL", "RECONCILIATION");
        verify(scope).syncWorkspaceNow(eq(workspace), any(), eq(SyncJobType.RECONCILIATION));

        var late = active.accessRestored(false, Instant.now());
        transactions.executeWithoutResult(tx -> {
            var stored =
                    connections.findActive(workspace, IntegrationKind.GITHUB).orElseThrow();
            stored.end();
            stored.connect(Instant.now());
        });
        transactions.executeWithoutResult(tx -> events.publishEvent(late));
        assertThat(jobs(workspace)).containsExactly("INITIAL", "RECONCILIATION");
    }

    private void connect(long workspace, String name) {
        provision.withToken(workspace, new GitHubPatConfig(null), name, "token", "connect-" + name);
    }

    private List<@Nullable UUID> waiting(long workspace) {
        return jdbc.queryForList("""
                SELECT id FROM event_publication WHERE event_type = ? AND completion_date IS NULL
                AND (serialized_event::jsonb ->> 'workspaceId')::bigint = ?
                """, UUID.class, ConnectionAccessRestoredEvent.class.getName(), workspace);
    }

    private List<@Nullable String> jobs(long workspace) {
        return jdbc.queryForList(
                "SELECT type FROM sync_job WHERE workspace_id = ? ORDER BY id", String.class, workspace);
    }
}
