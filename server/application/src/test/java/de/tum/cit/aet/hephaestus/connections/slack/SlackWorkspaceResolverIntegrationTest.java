package de.tum.cit.aet.hephaestus.connections.slack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.slack.connect.SlackConfig;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import org.jspecify.annotations.Nullable;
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
        var connection =
                new Connection(owner.getId(), IntegrationKind.SLACK, "T-ROUTE", new SlackConfig("T-OTHER", null, null));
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
    void shouldNameTheActiveWorkspaceBesideSeveralDisconnectedOnes() {
        connect(workspace(), "T-MANY", IntegrationState.UNINSTALLED);
        connect(workspace(), "T-MANY", IntegrationState.UNINSTALLED);
        Workspace active = workspace();
        connect(active, "T-MANY", IntegrationState.ACTIVE);

        assertThat(resolver.resolveWorkspaceId("T-MANY")).contains(active.getId());
    }

    /** Two servers read the same row, so no server can keep the bot of the installation before. */
    @Test
    void shouldNameTheNewBotOnceTheWorkspaceConnectedAgainWithAnotherApp() {
        Workspace workspace = workspace();
        Connection before = connect(workspace, "T-REBOT", IntegrationState.ACTIVE, "U-OLD");
        assertThat(resolver.findBotUserId(workspace.getId())).contains("U-OLD");

        before.setConfig(slack("T-REBOT", "U-NEW"));
        connections.saveAndFlush(before);

        assertThat(resolver.findBotUserId(workspace.getId())).contains("U-NEW");
    }

    @Test
    void shouldNameNoBotWithoutAnActiveConnection() {
        Workspace workspace = workspace();
        connect(workspace, "T-NOBOT", IntegrationState.UNINSTALLED, "U-OLD");

        assertThat(resolver.findBotUserId(workspace.getId())).isEmpty();
    }

    private Workspace workspace() {
        String slug = "slack-team-" + System.nanoTime();
        return createWorkspace(slug, "Slack team", slug, AccountType.ORG, persistUser(slug + "-owner"));
    }

    private void connect(Workspace workspace, String team, IntegrationState state) {
        connect(workspace, team, state, null);
    }

    private Connection connect(Workspace workspace, String team, IntegrationState state, @Nullable String bot) {
        Connection connection = new Connection(workspace.getId(), IntegrationKind.SLACK, team, slack(team, bot));
        ConnectionFixtures.reachState(connection, state);
        return connections.saveAndFlush(connection);
    }

    private static ConnectionConfig slack(String team, @Nullable String bot) {
        return new SlackConfig(team, bot, null, null, null);
    }
}
