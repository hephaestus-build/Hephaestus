package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.work.sync.api.ConnectionSync;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.core.EventSerializer;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The shared test application drops each task of the monitoring executor, so it loses each dispatch after the commit, as
 * a stop of the server does. The later read has only the row of the registry.
 */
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
    private EventSerializer serializer;

    @Autowired
    private ConnectionSync sync;

    @Test
    void shouldStoreTheFirstReadWithTheConnectionAndResumeItOnceAfterAStop() {
        String name = "first-" + UUID.randomUUID();
        long workspace = createWorkspace(name, name, name, AccountType.ORG, persistUser(name))
                .getId();
        transactions.executeWithoutResult(tx -> {
            connect(workspace, name);
            assertThat(waiting(workspace)).hasSize(1);
            tx.setRollbackOnly();
        });
        assertThat(waiting(workspace)).isEmpty();
        assertThat(connections.findActive(workspace, IntegrationKind.GITHUB)).isEmpty();
        transactions.executeWithoutResult(tx -> connect(workspace, name));
        var active = connections.findActive(workspace, IntegrationKind.GITHUB).orElseThrow();
        var fact = stored(workspace);
        assertThat(fact)
                .isEqualTo(new ConnectionAccessRestoredEvent(
                        active.getId(),
                        workspace,
                        IntegrationKind.GITHUB,
                        active.getLifecycleGeneration(),
                        true,
                        active.getActivatedAt()));
        assertThat(jobs(workspace)).isEmpty();

        read(fact);
        assertThat(jobs(workspace)).containsExactly("INITIAL");
        read(fact);
        assertThat(jobs(workspace)).containsExactly("INITIAL");
    }

    @Test
    void shouldReadAGapOnceAndIgnoreALaterDeliveryFromBeforeTheReconnect() {
        String name = "gap-" + UUID.randomUUID();
        long workspace = createWorkspace(name, name, name, AccountType.ORG, persistUser(name))
                .getId();
        transactions.executeWithoutResult(tx -> connect(workspace, name));
        read(stored(workspace));
        var active = connections.findActive(workspace, IntegrationKind.GITHUB).orElseThrow();
        var gap = active.accessRestored(false, Instant.now());
        read(gap);
        read(gap);
        assertThat(jobs(workspace)).containsExactly("INITIAL", "RECONCILIATION");

        var late = active.accessRestored(false, Instant.now());
        transactions.executeWithoutResult(tx -> {
            var stored =
                    connections.findActive(workspace, IntegrationKind.GITHUB).orElseThrow();
            stored.end();
            stored.connect(Instant.now());
        });
        read(late);
        assertThat(jobs(workspace)).containsExactly("INITIAL", "RECONCILIATION");
    }

    private void connect(long workspace, String name) {
        provision.withToken(workspace, new GitHubPatConfig(null), name, "token", "connect-" + name);
    }

    /** Calls the listener itself, because its proxy gives the work to the executor that drops it. */
    private void read(ConnectionAccessRestoredEvent fact) {
        ConnectionSync listener = AopTestUtils.getUltimateTargetObject(sync);
        listener.on(fact);
    }

    private ConnectionAccessRestoredEvent stored(long workspace) {
        return serializer.deserialize(
                Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT serialized_event FROM event_publication WHERE id = ?",
                        String.class,
                        waiting(workspace).getFirst())),
                ConnectionAccessRestoredEvent.class);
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
