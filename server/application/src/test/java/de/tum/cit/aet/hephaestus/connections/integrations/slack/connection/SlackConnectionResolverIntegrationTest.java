package de.tum.cit.aet.hephaestus.connections.integrations.slack.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.StoredTeam;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.credential.SlackGrants;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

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

    @Autowired
    private SlackConnectionResolver resolver;

    @Autowired
    private SlackGrants grants;

    @Autowired
    private CredentialBundleConverter credentials;

    @Autowired
    private PlatformTransactionManager transactions;

    @Test
    void shouldNameTheInstalledTeamWhenItDoesNotMatchTheRoute() {
        var owner = workspace();
        var connection = new Connection(owner.getId(), IntegrationKind.SLACK, new SlackConfig("T-OTHER", null, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        assertThat(resolver.findActive(owner.getId())).map(MessageTeam::teamId).contains("T-OTHER");
    }

    @Test
    void shouldNameTheWorkspaceOfTheTeamsActiveConnection() {
        Workspace workspace = workspace();
        connect(workspace, "T-BOUND", ConnectionState.ACTIVE);

        assertThat(resolver.findWorkspaceId("T-BOUND")).contains(workspace.getId());
    }

    @Test
    void shouldNameNoWorkspaceForATeamThatNoActiveConnectionHolds() {
        connect(workspace(), "T-ENDED", ConnectionState.DISCONNECTED);

        assertThat(resolver.findWorkspaceId("T-UNBOUND")).isEmpty();
        assertThat(resolver.findWorkspaceId("T-ENDED")).isEmpty();
        assertThat(resolver.findWorkspaceId("")).isEmpty();
    }

    @Test
    void shouldRefuseASecondActiveConnectionOfTheTeamSoNoTeamNamesTwoWorkspaces() {
        Workspace first = workspace();
        connect(first, "T-SHARED", ConnectionState.ACTIVE);

        assertThatThrownBy(() -> connect(workspace(), "T-SHARED", ConnectionState.ACTIVE))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_connection_one_active_slack_per_team");
        assertThat(resolver.findWorkspaceId("T-SHARED")).contains(first.getId());
    }

    @Test
    void shouldNameOnlyTheActiveWorkspaceWhenTheTeamWasConnectedElsewhereBefore() {
        Workspace before = workspace();
        connect(before, "T-MOVED", ConnectionState.DISCONNECTED);
        Workspace now = workspace();
        connect(now, "T-MOVED", ConnectionState.ACTIVE);

        assertThat(resolver.findWorkspaceId("T-MOVED")).contains(now.getId());
    }

    @Test
    void shouldNameTheActiveWorkspaceBesideSeveralDisconnectedOnes() {
        connect(workspace(), "T-MANY", ConnectionState.DISCONNECTED);
        connect(workspace(), "T-MANY", ConnectionState.DISCONNECTED);
        Workspace active = workspace();
        connect(active, "T-MANY", ConnectionState.ACTIVE);

        assertThat(resolver.findWorkspaceId("T-MANY")).contains(active.getId());
    }

    /** Two servers read the same row, so no server can keep the bot of the installation before. */
    @Test
    void shouldNameTheNewBotOnceTheWorkspaceConnectedAgainWithAnotherApp() {
        Workspace workspace = workspace();
        Connection before = connect(workspace, "T-REBOT", ConnectionState.ACTIVE, "U-OLD");
        assertThat(resolver.findActive(workspace.getId()))
                .map(MessageTeam::botUserId)
                .contains("U-OLD");

        before.setConfig(slack("T-REBOT", "U-NEW"));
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

        assertThat(resolver.findStoredWorkspaceId("T-REMOVED")).contains(workspace.getId());
        assertThat(resolver.findWorkspaceId("T-REMOVED")).isEmpty();
        assertThat(resolver.findActive(workspace.getId())).isEmpty();
    }

    @Test
    void shouldPreferTheActiveConnectionForAChangeOfStoredMessages() {
        removeAndKeep(workspace(), "T-BOTH");
        removeAndKeep(workspace(), "T-BOTH");
        Workspace now = workspace();
        connect(now, "T-BOTH", ConnectionState.ACTIVE);

        assertThat(resolver.findStoredWorkspaceId("T-BOTH")).contains(now.getId());
    }

    @Test
    void shouldFindNoStoredMessagesAfterTheErasureOrInTwoWorkspaces() {
        connect(workspace(), "T-ERASED", ConnectionState.DISCONNECTED);
        removeAndKeep(workspace(), "T-TWICE");
        removeAndKeep(workspace(), "T-TWICE");

        assertThat(resolver.findStoredWorkspaceId("T-ERASED")).isEmpty();
        assertThat(resolver.findStoredWorkspaceId("T-TWICE")).isEmpty();
        assertThat(resolver.findStoredWorkspaceId("")).isEmpty();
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
        var meanwhile = new TransactionTemplate(transactions);
        meanwhile.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        var grant = grants.find(workspace.getId(), "T-LATER", ConnectionPurpose.WORK, () -> {
            assertThat(resolver.findActive(workspace.getId()))
                    .map(MessageTeam::teamId)
                    .contains("T-ELIGIBLE");
            meanwhile.executeWithoutResult(
                    _ -> connections.findById(connection.getId()).orElseThrow().setConfig(slack("T-LATER", null)));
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
        Connection connection = new Connection(workspace.getId(), IntegrationKind.SLACK, slack(team, null));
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
        Connection connection = new Connection(workspace.getId(), IntegrationKind.SLACK, slack(team, bot));
        ConnectionFixtures.reachState(connection, state);
        return connections.saveAndFlush(connection);
    }

    private static ConnectionConfig slack(String team, @Nullable String bot) {
        return new SlackConfig(team, bot, null, null, null);
    }
}
