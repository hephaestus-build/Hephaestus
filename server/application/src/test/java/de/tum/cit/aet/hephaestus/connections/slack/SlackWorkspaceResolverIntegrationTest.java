package de.tum.cit.aet.hephaestus.connections.slack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * A signed Slack request names its workspace only through the one active connection of its team. A team that no
 * active connection holds names none, and the database refuses a second active connection of a team, so no team can
 * name two workspaces.
 */
class SlackWorkspaceResolverIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private SlackWorkspaceResolver resolver;

    @Test
    void shouldRejectChannelMessagesWhenTheInstalledTeamDoesNotMatchTheRoute() {
        var owner = workspace();
        var connection = new Connection(
                owner,
                IntegrationKind.SLACK,
                "T-ROUTE",
                new ConnectionConfig.SlackConfig("T-OTHER", null, null, Set.of()));
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        connections.saveAndFlush(connection);
        assertThat(resolver.resolveChannelWorkspaceId("T-ROUTE")).isEmpty();
    }

    @Test
    void shouldNameTheWorkspaceOfTheTeamsActiveConnection() {
        Workspace workspace = workspace();
        connect(workspace, "T-BOUND", IntegrationState.ACTIVE);

        assertThat(resolver.resolveWorkspaceId("T-BOUND")).contains(workspace.getId());
        assertThat(resolver.resolveChannelWorkspaceId("T-BOUND")).contains(workspace.getId());
    }

    @Test
    void shouldNameNoWorkspaceForATeamThatNoActiveConnectionHolds() {
        connect(workspace(), "T-ENDED", IntegrationState.UNINSTALLED);

        assertThat(resolver.resolveWorkspaceId("T-UNBOUND")).isEmpty();
        assertThat(resolver.resolveWorkspaceId("T-ENDED")).isEmpty();
        assertThat(resolver.resolveChannelWorkspaceId("T-ENDED")).isEmpty();
        assertThat(resolver.resolveWorkspaceId("")).isEmpty();
    }

    @Test
    void shouldRefuseASecondActiveConnectionOfTheTeamSoNoTeamNamesTwoWorkspaces() {
        Workspace first = workspace();
        connect(first, "T-SHARED", IntegrationState.ACTIVE);

        assertThatThrownBy(() -> connect(workspace(), "T-SHARED", IntegrationState.ACTIVE))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_connection_one_active_slack_per_team");
        assertThat(resolver.resolveWorkspaceId("T-SHARED")).contains(first.getId());
    }

    @Test
    void shouldNameOnlyTheActiveWorkspaceWhenTheTeamWasConnectedElsewhereBefore() {
        Workspace before = workspace();
        connect(before, "T-MOVED", IntegrationState.UNINSTALLED);
        Workspace now = workspace();
        connect(now, "T-MOVED", IntegrationState.ACTIVE);

        assertThat(resolver.resolveWorkspaceId("T-MOVED")).contains(now.getId());
    }

    @Test
    void shouldNameTheWorkspaceOfASuspendedConnectionForAnUninstall() {
        Workspace workspace = workspace();
        connect(workspace, "T-PAUSED", IntegrationState.SUSPENDED);

        assertThat(resolver.resolveWorkspaceId("T-PAUSED")).isEmpty();
        assertThat(resolver.resolveWorkspaceIdForUninstall("T-PAUSED")).contains(workspace.getId());
    }

    @Test
    void shouldNameTheActiveWorkspaceForAnUninstallWhenAnotherConnectionOfTheTeamIsSuspended() {
        connect(workspace(), "T-BOTH", IntegrationState.SUSPENDED);
        Workspace active = workspace();
        connect(active, "T-BOTH", IntegrationState.ACTIVE);

        assertThat(resolver.resolveWorkspaceIdForUninstall("T-BOTH")).contains(active.getId());
    }

    @Test
    void shouldNameNoWorkspaceForAnUninstallWhenTwoSuspendedConnectionsHoldTheTeam() {
        connect(workspace(), "T-TWICE", IntegrationState.SUSPENDED);
        connect(workspace(), "T-TWICE", IntegrationState.SUSPENDED);
        connect(workspace(), "T-GONE", IntegrationState.UNINSTALLED);

        assertThat(resolver.resolveWorkspaceIdForUninstall("T-TWICE")).isEmpty();
        assertThat(resolver.resolveWorkspaceIdForUninstall("T-GONE")).isEmpty();
    }

    @Test
    void shouldNameTheActiveWorkspaceForAnUninstallBesideSeveralSuspendedOnes() {
        connect(workspace(), "T-MANY", IntegrationState.SUSPENDED);
        connect(workspace(), "T-MANY", IntegrationState.SUSPENDED);
        connect(workspace(), "T-MANY", IntegrationState.SUSPENDED);
        Workspace active = workspace();
        connect(active, "T-MANY", IntegrationState.ACTIVE);

        assertThat(resolver.resolveWorkspaceIdForUninstall("T-MANY")).contains(active.getId());
        assertThat(resolver.resolveWorkspaceId("T-MANY")).contains(active.getId());
    }

    private Workspace workspace() {
        String slug = "slack-team-" + System.nanoTime();
        return createWorkspace(slug, "Slack team", slug, AccountType.ORG, persistUser(slug + "-owner"));
    }

    private void connect(Workspace workspace, String team, IntegrationState state) {
        Connection connection = new Connection(
                workspace, IntegrationKind.SLACK, team, new ConnectionConfig.SlackConfig(team, null, null, Set.of()));
        ConnectionFixtures.reachState(connection, state);
        connections.saveAndFlush(connection);
    }
}
