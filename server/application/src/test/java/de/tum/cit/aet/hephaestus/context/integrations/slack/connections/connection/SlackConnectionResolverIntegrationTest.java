package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.StoredTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential.SlackGrants;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.TransactionDefinition;

/**
 * A signed Slack request names its workspace only through the one active connection of its team. A team that no
 * active connection holds names none, and the database refuses a second active connection of a team, so no team can
 * name two workspaces.
 */
class SlackConnectionResolverIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    private SlackConnectionResolver resolver;

    /** Each call of this test binds the workspace that it names. */
    @Autowired
    void callers(FixtureSql fixtures, SlackConnectionResolver resolver) {
        this.resolver = fixtures.asWorkspaceCaller(resolver);
    }

    @Autowired
    private SlackGrants grants;

    @Autowired
    private CredentialBundleConverter credentials;

    @Test
    void shouldNameTheInstalledTeamWhenItDoesNotMatchTheRoute() {
        var owner = workspace();
        var connection = ConnectionFixtures.slack(owner.getId(), new SlackConfig("T-OTHER", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        assertThat(resolver.findActive(owner.getId())).map(MessageTeam::teamId).contains("T-OTHER");
    }

    @Test
    void shouldKeepTwoAppsInstalledInTheSameSlackTeamSeparate() {
        var first = workspace();
        var second = workspace();
        var left = connect(first, "T-SHARED", ConnectionState.ACTIVE, "U-FIRST");
        var right = connect(second, "T-SHARED", ConnectionState.ACTIVE, "U-SECOND");
        assertThat(left.getAppId()).isNotNull().isNotEqualTo(right.getAppId());
        assertThat(resolver.findActive(first.getId()))
                .map(MessageTeam::botUserId)
                .contains("U-FIRST");
        assertThat(resolver.findActive(second.getId()))
                .map(MessageTeam::botUserId)
                .contains("U-SECOND");
    }

    /** Two servers read the same row, so no server can keep the bot of the installation before. */
    @Test
    void shouldNameTheNewBotOnceTheWorkspaceConnectedAgainWithAnotherApp() {
        Workspace workspace = workspace();
        Connection before = connect(workspace, "T-REBOT", ConnectionState.ACTIVE, "U-OLD");
        assertThat(resolver.findActive(workspace.getId()))
                .map(MessageTeam::botUserId)
                .contains("U-OLD");

        before.setConfig(new SlackConfig("T-REBOT", "U-NEW", null, null, null, before.getAppId()));
        connections.saveAndFlush(before);

        assertThat(resolver.findActive(workspace.getId()))
                .map(MessageTeam::botUserId)
                .contains("U-NEW");
    }

    @Test
    void shouldNameNoBotWithoutAnActiveConnection() {
        Workspace workspace = workspace();
        connect(workspace, "T-NOBOT", ConnectionState.DISCONNECTED, "U-OLD");

        assertThat(resolver.findActive(workspace.getId())).isEmpty();
    }

    @Test
    void shouldFindTheStoredMessagesOfARemovedConnectionButNoPlaceForNewOnes() {
        Workspace workspace = workspace();
        removeAndKeep(workspace, "T-REMOVED");

        assertThat(resolver.findStored(workspace.getId())).singleElement().satisfies(team -> {
            assertThat(team.teamId()).isEqualTo("T-REMOVED");
            assertThat(team.removed()).isTrue();
        });
        assertThat(resolver.findActive(workspace.getId())).isEmpty();
    }

    @Test
    void shouldKeepARemovedInstallSeparateFromAnActiveOneInAnotherWorkspace() {
        var before = workspace();
        removeAndKeep(before, "T-BOTH");
        var now = workspace();
        var current = connect(now, "T-BOTH", ConnectionState.ACTIVE);
        assertThat(resolver.findStored(before.getId())).singleElement().satisfies(team -> {
            assertThat(team.removed()).isTrue();
            assertThat(team.connectionId()).isNotEqualTo(current.getId());
        });
        assertThat(resolver.findStored(now.getId())).singleElement().satisfies(team -> {
            assertThat(team.removed()).isFalse();
            assertThat(team.connectionId()).isEqualTo(current.getId());
        });
    }

    @Test
    void shouldFindNoStoredMessagesAfterErasure() {
        var erased = workspace();
        connect(erased, "T-ERASED", ConnectionState.DISCONNECTED);
        assertThat(resolver.findStored(erased.getId())).isEmpty();
    }

    @Test
    void shouldListTheStoredTeamsWithTheActiveOneFirst() {
        Workspace workspace = workspace();
        connect(workspace, "T-LIST-ERASED", ConnectionState.DISCONNECTED);
        Connection sooner = removeAndKeep(workspace, "T-LIST-SOONER", Duration.ofDays(1));
        Connection later = removeAndKeep(workspace, "T-LIST-LATER", Duration.ofDays(2));
        Connection active = connect(workspace, "T-LIST-ACTIVE", ConnectionState.ACTIVE);
        long id = workspace.getId();

        assertThat(resolver.findStored(id))
                .containsExactly(
                        new StoredTeam(id, active.getId(), "T-LIST-ACTIVE", null, false),
                        new StoredTeam(id, later.getId(), "T-LIST-LATER", null, true),
                        new StoredTeam(id, sooner.getId(), "T-LIST-SOONER", null, true));
        assertThat(resolver.findStored(workspace().getId())).isEmpty();
    }

    @Test
    void shouldListEachWorkspaceThatStoresMessagesOnce() {
        Workspace connected = workspace();
        connect(connected, "T-SWEEP-ACTIVE", ConnectionState.ACTIVE);
        removeAndKeep(connected, "T-SWEEP-BEFORE");
        Workspace removed = workspace();
        removeAndKeep(removed, "T-SWEEP-REMOVED");
        Workspace erased = workspace();
        connect(erased, "T-SWEEP-ERASED", ConnectionState.DISCONNECTED);

        assertThat(resolver.findStoredWorkspaceIds())
                .doesNotContain(erased.getId())
                .containsOnlyOnce(connected.getId(), removed.getId());
    }

    /** Reviews wait on this answer. A suspended workspace must not turn it into an ended connection. */
    @Test
    void shouldSayThatTheTokenIsRefusedAlsoWhileTheWorkspaceIsSuspended() {
        Workspace workspace = workspace();
        Connection connection = connect(workspace, "T-REFUSED", ConnectionState.ACTIVE);
        Instant since = Instant.parse("2026-09-02T00:00:00Z");
        ConnectionFixtures.report(connection, ConnectionProblemType.CREDENTIAL_REFUSED, since);
        connection = connections.saveAndFlush(connection);
        workspace.suspend();
        workspaces.saveAndFlush(workspace);

        assertThat(resolver.findUse(workspace.getId())).isEqualTo(ConnectionFixtures.TOKEN_REFUSED);
        assertThat(resolver.removedAt(workspace.getId())).contains(since);
        assertThat(resolver.findActive(workspace.getId()))
                .contains(new MessageTeam(
                        workspace.getId(), "T-REFUSED", null, connection.fencingToken(), connection.getActivatedAt()));
    }

    /** The person was eligible in the team of the first read, so the team that connects meanwhile gets no reply. */
    @Test
    void shouldAnswerForTheTeamThatWasConnectedWhenThePersonWasEligible() {
        Workspace workspace = workspace();
        Connection connection = connect(workspace, "T-ELIGIBLE", ConnectionState.ACTIVE, null);
        connection.setCredentials(new BearerToken("xoxb-eligible", null), credentials);
        connections.saveAndFlush(connection);
        var meanwhile = fixtureSql.transactionsOf(workspace.getId());
        meanwhile.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        var grant = grants.find(workspace.getId(), "T-LATER", ConnectionPurpose.WORK, () -> {
            assertThat(resolver.findActive(workspace.getId()))
                    .map(MessageTeam::teamId)
                    .contains("T-ELIGIBLE");
            meanwhile.executeWithoutResult(_ -> connections
                    .findById(connection.getId())
                    .orElseThrow()
                    .setConfig(new SlackConfig("T-LATER", null, null, null, null, connection.getAppId())));
            return true;
        });

        assertThat(grant).isEmpty();
        assertThat(grants.find(workspace.getId(), "T-LATER", ConnectionPurpose.WORK, () -> true))
                .isPresent();
    }

    private void removeAndKeep(Workspace workspace, String team) {
        removeAndKeep(workspace, team, Duration.ofDays(1));
    }

    private Connection removeAndKeep(Workspace workspace, String team, Duration untilErasure) {
        Connection connection = ConnectionFixtures.slack(workspace.getId(), slack(team, null));
        ConnectionFixtures.removeAndKeepData(connection, Instant.now().plus(untilErasure));
        return connections.saveAndFlush(connection);
    }

    private Workspace workspace() {
        String slug = "slack-team-" + System.nanoTime();
        return createWorkspace(slug, "Slack team", slug, AccountType.ORG, persistUser(slug + "-owner"));
    }

    private Connection connect(Workspace workspace, String team, ConnectionState state) {
        return connect(workspace, team, state, null);
    }

    private Connection connect(Workspace workspace, String team, ConnectionState state, @Nullable String bot) {
        Connection connection = ConnectionFixtures.slack(workspace.getId(), slack(team, bot));
        ConnectionFixtures.reachState(connection, state);
        return connections.saveAndFlush(connection);
    }

    private static SlackConfig slack(String team, @Nullable String bot) {
        return new SlackConfig(team, bot, null, null);
    }
}
