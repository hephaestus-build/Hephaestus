package de.tum.cit.aet.hephaestus.context.entities.items.scm.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubConnectionStrategy;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class SourceWritesIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private SourceWrites sourceWrites;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private GitHubConnectionStrategy strategy;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private Workspace workspace;
    private long workspaceId;

    @BeforeEach
    void connectedWorkspace() {
        long installationId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        String slug = "writes-" + UUID.randomUUID();
        workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(installationId, slug)
                        .withSlug(slug),
                installationId);
        workspaceId = Objects.requireNonNull(workspace.getId());
    }

    @Test
    void shouldLetTwoWritesOfOneConnectionRunTogetherAndMakeADisconnectWaitForThem() throws Exception {
        var grant = sourceWrites.begin(workspaceId, IntegrationKind.GITHUB);

        var running = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> assertThat(sourceWrites.write(grant, () -> "stored")).isEqualTo("stored"));
        var other = CompletableFuture.supplyAsync(
                OrganizationJobs.captureSupplier(() -> sourceWrites.write(grant, () -> "stored")));
        assertThat(other.get(20, TimeUnit.SECONDS)).isEqualTo("stored");
        var disconnect = CompletableFuture.runAsync(OrganizationJobs.capture(this::disconnect));
        running.commitAfter(disconnect, () -> assertThat(disconnect).isNotDone());

        disconnect.get(20, TimeUnit.SECONDS);
        assertThat(sourceWrites.find(workspaceId, IntegrationKind.GITHUB)).isEmpty();
    }

    @Test
    void shouldRunNoWriteOfAReadThatBeganBeforeTheDisconnect() {
        var grant = sourceWrites.begin(workspaceId, IntegrationKind.GITHUB);
        disconnect();
        var written = new AtomicBoolean();

        assertThatThrownBy(() -> sourceWrites.write(grant, () -> {
                    written.set(true);
                    return null;
                }))
                .isInstanceOf(ConnectionEndedException.class);

        assertThat(written).isFalse();
    }

    @Test
    void shouldEndAGitHubReadWhenTheWorkspaceChangedToGitLab() {
        var grant = sourceWrites.begin(workspaceId, IntegrationKind.GITHUB);
        disconnect();
        WorkspaceTestFixtures.connectGitLab(connections, workspace, "https://gitlab.example.com");

        assertThatThrownBy(() -> sourceWrites.begin(workspaceId, IntegrationKind.GITHUB))
                .isInstanceOf(ConnectionEndedException.class);
        assertThatThrownBy(() -> sourceWrites.write(grant, () -> "stored"))
                .isInstanceOf(ConnectionEndedException.class);
    }

    private void disconnect() {
        connectionLifecycle.disconnect(
                connections.findByWorkspaceId(workspaceId).getFirst(),
                Cause.byAccount("DISCONNECT", "ADMIN", null, UUID.randomUUID().toString(), null),
                strategy);
    }
}
