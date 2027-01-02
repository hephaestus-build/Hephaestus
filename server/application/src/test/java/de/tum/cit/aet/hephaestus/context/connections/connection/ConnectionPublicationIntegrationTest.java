package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WaitingConnectionReads;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The shared test application drops each task of the monitoring executor, so it loses each dispatch after the commit, as
 * a stop of the server does. The later read has only the row of the registry.
 */
class ConnectionPublicationIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private BeanFactory beans;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WaitingConnectionReads reads;

    /** Each call of this test binds the workspace that it names, as its request or job does. */
    @BeforeEach
    void bindEachCall() {
        connections = fixtureSql.asWorkspaceCaller(connections);
        reads = fixtureSql.asWorkspaceCaller(reads);
    }

    @Test
    void shouldStoreTheFirstReadWithTheConnectionAndResumeItOnceAfterAStop() {
        String name = "first-" + UUID.randomUUID();
        long workspace = createWorkspace(name, name, name, AccountType.ORG, persistUser(name))
                .getId();
        fixtureSql.transactionsOf(workspace).executeWithoutResult(tx -> {
            connect(workspace, name);
            assertThat(reads.of(workspace)).hasSize(1);
            tx.setRollbackOnly();
        });
        assertThat(reads.of(workspace)).isEmpty();
        assertThat(connections.findActive(workspace, IntegrationKind.GITHUB)).isEmpty();
        fixtureSql.transactionsOf(workspace).executeWithoutResult(tx -> connect(workspace, name));
        var active = connections.findActive(workspace, IntegrationKind.GITHUB).orElseThrow();
        var fact = reads.of(workspace).getFirst();
        assertThat(fact)
                .isEqualTo(new ConnectionAccessRestoredEvent(
                        active.getId(),
                        workspace,
                        IntegrationKind.GITHUB,
                        active.getLifecycleGeneration(),
                        true,
                        active.getActivatedAt()));
        assertThat(jobs(workspace)).isEmpty();

        reads.start(fact);
        assertThat(jobs(workspace)).containsExactly("INITIAL");
        reads.start(fact);
        assertThat(jobs(workspace)).containsExactly("INITIAL");
    }

    @Test
    void shouldReadAGapOnceAndIgnoreALaterDeliveryFromBeforeTheReconnect() {
        String name = "gap-" + UUID.randomUUID();
        long workspace = createWorkspace(name, name, name, AccountType.ORG, persistUser(name))
                .getId();
        fixtureSql.transactionsOf(workspace).executeWithoutResult(tx -> connect(workspace, name));
        reads.start(reads.of(workspace).getFirst());
        var active = connections.findActive(workspace, IntegrationKind.GITHUB).orElseThrow();
        var gap = active.accessRestored(false, Instant.now());
        reads.start(gap);
        reads.start(gap);
        assertThat(jobs(workspace)).containsExactly("INITIAL", "RECONCILIATION");

        var late = active.accessRestored(false, Instant.now());
        fixtureSql.transactionsOf(workspace).executeWithoutResult(tx -> {
            var stored =
                    connections.findActive(workspace, IntegrationKind.GITHUB).orElseThrow();
            stored.end();
            stored.connect(Instant.now());
        });
        reads.start(late);
        assertThat(jobs(workspace)).containsExactly("INITIAL", "RECONCILIATION");
    }

    private void connect(long workspace, String name) {
        TokenConnections.connect(beans, workspace, new GitHubPatConfig(null, workspace), name, "token");
    }

    private List<@Nullable String> jobs(long workspace) {
        return jdbc.queryForList(
                "SELECT type FROM sync_job WHERE workspace_id = ? ORDER BY id", String.class, workspace);
    }
}
