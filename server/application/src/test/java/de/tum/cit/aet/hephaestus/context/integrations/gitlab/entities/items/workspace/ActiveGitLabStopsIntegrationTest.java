package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.TokenConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.ActiveGitLabStops.Stop;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.ActiveGitLabStops.StoppedProjects;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

class ActiveGitLabStopsIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String SERVER = "https://gitlab-stops.example.test";
    private static final String OTHER_SERVER = "https://gitlab-stops-other.example.test";
    private static final long PROJECT = 7001L;
    private static final long OTHER_PROJECT = 7002L;

    @Autowired
    private ActiveGitLabStops stops;

    @Autowired
    private BeanFactory beans;

    @Autowired
    private ConnectionLifecycle lifecycle;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private ReplaceToken tokens;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private WorkspaceLifecycleService workspaceLifecycle;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    /** Each call is a request or a job of the workspace that it names. */
    @BeforeEach
    void callInTheNamedWorkspace() {
        stops = fixtureSql.asWorkspaceCaller(stops);
        erasures = fixtureSql.asWorkspaceCaller(erasures);
    }

    @Test
    void shouldKeepAnUnassignedStopOnPeersWhenOneConnectionIncludesTheProject() {
        var workspace = connected("unassigned");
        long id = workspace.getId();
        var first = disconnect(workspace);
        connectTo(workspace, SERVER);
        inWorkspace(workspace, status -> {
            stops.stop(id, active(workspace).getId(), PROJECT, UUID.randomUUID());
            jdbc.update(
                    "UPDATE gitlab.stopped_project SET connection_id=NULL WHERE workspace_id=? AND native_id=?",
                    id,
                    PROJECT);
        });
        assertThat(stopped(workspace).stops()).containsExactly(new Stop(PROJECT, null));
        stops.include(id, active(workspace).getId(), PROJECT);
        stops.include(id, active(workspace).getId(), PROJECT);
        assertThat(stopped(workspace).stops()).isEmpty();
        assertThat(stops.find(id, first.getId())).isEmpty();
        assertThat(stops.stop(id, first.getId(), PROJECT, null)).isFalse();
        assertThat(stops.include(id, first.getId(), PROJECT)).isFalse();
        var second = disconnect(workspace);
        reconnect(first);
        assertThat(stopped(workspace).stops()).containsExactly(new Stop(PROJECT, null));
        disconnect(workspace);
        reconnect(second);
        assertThat(stopped(workspace).stops()).isEmpty();
        assertThat(stops.stopAgain(id, second.getId(), PROJECT)).isTrue();
        assertThat(stopped(workspace).stops()).containsExactly(new Stop(PROJECT, null));
    }

    @Test
    void shouldKeepOneReceiptForEachStoppedProjectOfTheWorkspaceUntilItIsIncludedAgain() {
        var own = connected("one");
        var other = connected("two");
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID kept = UUID.randomUUID();
        assertThat(stops.stop(own.getId(), active(own).getId(), OTHER_PROJECT, kept))
                .isTrue();
        assertThat(stops.stop(other.getId(), active(other).getId(), PROJECT, kept))
                .isTrue();

        assertThat(stops.stop(own.getId(), active(own).getId(), PROJECT, first)).isTrue();
        assertThat(stopped(own).receipt(PROJECT)).contains(first);
        assertThat(stops.stop(own.getId(), active(own).getId(), PROJECT, second))
                .isTrue();
        assertThat(stopped(own).receipt(PROJECT))
                .as("a new Stop replaces the receipt")
                .contains(second);
        assertThat(stops.stop(own.getId(), active(own).getId(), PROJECT, null)).isTrue();
        assertThat(stopped(own).excludes(PROJECT))
                .as("a spent receipt keeps the stop")
                .isTrue();
        assertThat(stopped(own).receipt(PROJECT)).isEmpty();
        assertThat(stops.include(own.getId(), active(own).getId(), PROJECT)).isTrue();
        assertThat(stopped(own).stops()).containsExactly(new Stop(OTHER_PROJECT, kept));

        // A recovery can have no stop to spend.
        assertThat(stops.stop(own.getId(), active(own).getId(), PROJECT, null)).isTrue();
        assertThat(stopped(own).stops())
                .containsExactlyInAnyOrder(new Stop(PROJECT, null), new Stop(OTHER_PROJECT, kept));
        assertThat(stopped(other).stops()).as("the other workspace").containsExactly(new Stop(PROJECT, kept));
    }

    @Test
    void shouldFindTheRegisteredServerWhenTheWorkspaceConnectedAsTheServerConnectsIt() {
        String server = "https://gitlab-stops-" + UUID.randomUUID() + ".example.test";
        assertThat(providers.findByTypeAndServerUrl(IdentityProviderType.GITLAB, server))
                .isEmpty();
        var workspace = workspace("registered");
        TokenConnections.connect(
                beans,
                workspace.getId(),
                new GitLabConfig(server, 42L, null),
                Objects.requireNonNull(workspace.getAccountLogin()),
                "synthetic-first");

        assertThat(providers.findByTypeAndServerUrl(IdentityProviderType.GITLAB, server))
                .isPresent();
        UUID receipt = UUID.randomUUID();
        assertThat(stops.stop(workspace.getId(), active(workspace).getId(), PROJECT, receipt))
                .isTrue();
        assertThat(stopped(workspace))
                .isEqualTo(new StoppedProjects(
                        active(workspace).fencingToken(),
                        server,
                        workspace.getAccountLogin(),
                        List.of(new Stop(PROJECT, receipt))));
    }

    @Test
    void shouldKeepTheStopWhenTheTokenChangesOrTheWorkspaceConnectsTheServerAgain() {
        var workspace = connected("again");
        UUID receipt = UUID.randomUUID();
        stops.stop(workspace.getId(), active(workspace).getId(), PROJECT, receipt);

        ConnectionFixtures.storeToken(
                tokens, connections, workspace.getId(), IntegrationKind.GITLAB, "synthetic-second");
        assertThat(stopped(workspace).receipt(PROJECT))
                .as("after a token change")
                .contains(receipt);

        var ended = disconnect(workspace);
        assertThat(stops.find(workspace.getId())).as("without a connection").isEmpty();
        assertThat(stops.stop(workspace.getId(), ended.getId(), OTHER_PROJECT, receipt))
                .isFalse();
        assertThat(stops.include(workspace.getId(), ended.getId(), PROJECT)).isFalse();

        reconnect(ended);
        assertThat(stopped(workspace).stops())
                .as("after the erasure of the ended connection and a reconnect")
                .containsExactly(new Stop(PROJECT, receipt));
    }

    @Test
    void shouldNotStopTheSameProjectNumberOnAnotherServer() {
        var workspace = connected("servers");
        UUID receipt = UUID.randomUUID();
        stops.stop(workspace.getId(), active(workspace).getId(), PROJECT, receipt);
        var first = disconnect(workspace);

        connectTo(workspace, OTHER_SERVER);
        assertThat(stopped(workspace).stops()).isEmpty();
        stops.stop(workspace.getId(), active(workspace).getId(), OTHER_PROJECT, null);
        assertThat(stopped(workspace).stops()).containsExactly(new Stop(OTHER_PROJECT, null));

        disconnect(workspace);
        reconnect(first);
        assertThat(stopped(workspace).stops()).containsExactly(new Stop(PROJECT, receipt));
    }

    /** Row security hides every stop from a transaction that bound no workspace. That must not read as "not stopped". */
    @Test
    void shouldRefuseToAnswerInATransactionThatBoundNoWorkspace() {
        var workspace = connected("unbound");
        stops.stop(workspace.getId(), active(workspace).getId(), PROJECT, null);

        assertThatThrownBy(() -> transactions.execute(status -> stops.find(workspace.getId())))
                .hasStackTraceContaining("no workspace is bound");
    }

    @Test
    void shouldListTheStopsOfAPausedWorkspace() {
        var workspace = connected("paused");
        stops.stop(workspace.getId(), active(workspace).getId(), PROJECT, null);

        workspaceLifecycle.suspendWorkspace(workspace.getWorkspaceSlug());

        assertThat(stopped(workspace).excludes(PROJECT)).isTrue();
    }

    @Test
    void shouldKeepTheReceiptWhenTheTransactionOfANewStopRollsBack() {
        var workspace = connected("rollback");
        UUID receipt = UUID.randomUUID();
        stops.stop(workspace.getId(), active(workspace).getId(), PROJECT, receipt);

        inWorkspace(workspace, status -> {
            assertThat(stops.stop(workspace.getId(), active(workspace).getId(), PROJECT, null))
                    .isTrue();
            assertThat(stopped(workspace).stops()).containsExactly(new Stop(PROJECT, null));
            status.setRollbackOnly();
        });

        assertThat(stopped(workspace).receipt(PROJECT)).contains(receipt);
    }

    /** A request or a job binds its workspace before its transaction begins. */
    private void inWorkspace(Workspace workspace, Consumer<TransactionStatus> work) {
        OrganizationJobs.workspace(workspace.getId()).run(() -> transactions.executeWithoutResult(work));
    }

    private StoppedProjects stopped(Workspace workspace) {
        return stops.find(workspace.getId()).orElseThrow();
    }

    private Workspace workspace(String name) {
        String slug = "stops-" + name + "-" + UUID.randomUUID().toString().substring(0, 8);
        return workspaces.saveAndFlush(
                WorkspaceTestFixtures.gitLabPatWorkspace(slug).withSlug(slug).build());
    }

    private Workspace connected(String name) {
        var workspace = workspace(name);
        connectTo(workspace, SERVER);
        return workspace;
    }

    /** An active connection as the database holds it, without the work that an activation starts. */
    private void connectTo(Workspace workspace, String server) {
        if (providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, server)
                .isEmpty()) {
            providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, server));
        }
        WorkspaceTestFixtures.connectGitLab(connections, workspace, server);
    }

    private Connection active(Workspace workspace) {
        return connections.findActive(workspace.getId(), IntegrationKind.GITLAB).orElseThrow();
    }

    /** Both steps of a disconnect: the connection ends, and then the data that it brought is erased. */
    private Connection disconnect(Workspace workspace) {
        var connection = active(workspace);
        lifecycle.disconnect(
                connection,
                new Cause(
                        "DISCONNECT", "SYSTEM", "stops-test", UUID.randomUUID().toString(), null),
                mock(ConnectionStrategy.class));
        assertThat(erasures.eraseDue(workspace.getId(), connection.getId()))
                .as("the second step ran")
                .isEqualTo(ConnectionErasures.Outcome.DONE);
        return connection;
    }

    private void reconnect(Connection ended) {
        ConnectionFixtures.connect(
                lifecycle, connections.findById(ended.getId()).orElseThrow());
    }
}
