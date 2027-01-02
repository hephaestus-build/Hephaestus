package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials.StoredCredential;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig.SourceAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Every provider call asks which connection it uses, so each answer is one read. A question about the settings alone
 * reads no credential, so an unreadable token cannot break it.
 */
class ActiveConnectionsIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String GITLAB = "https://gitlab.example.com";
    private static final String TOKEN = "glpat-stored-token";

    @Autowired
    private ActiveConnections sources;

    @Autowired
    private ConnectionStatus connectionStatus;

    @Autowired
    private RecordedConnections recorded;

    @Autowired
    private StoredCredentials credentials;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    /** Each call of this test binds the workspace that it names, as its request or job does. */
    @BeforeEach
    void bindEachCall() {
        sources = fixtureSql.asWorkspaceCaller(sources);
        connectionStatus = fixtureSql.asWorkspaceCaller(connectionStatus);
        recorded = fixtureSql.asWorkspaceCaller(recorded);
        credentials = fixtureSql.asWorkspaceCaller(credentials);
        connections = fixtureSql.asWorkspaceCaller(connections);
    }

    @Test
    void shouldReadTheConnectionAndItsTokenInTwoReadsWithoutPrintingTheToken() {
        var workspace = workspace("source-token");
        var gitlab = gitLab(workspace);

        var used = WorkFixtures.inWorkspace(
                workspace.getId(),
                () -> reads.measure(() -> credentialOf(workspace).orElseThrow()));
        var restored = WorkFixtures.inWorkspace(
                workspace.getId(),
                () -> reads.measure(() -> credentials
                        .find(workspace.getId(), IntegrationKind.GITLAB, ConnectionPurpose.RESTORE_READBACK)
                        .orElseThrow()));

        assertThat(used.cost().statements()).isEqualTo(2);
        assertThat(restored.cost().statements()).isEqualTo(2);
        assertThat(used.value()).isEqualTo(restored.value());
        assertThat(used.value().connection().id()).isEqualTo(gitlab.getId());
        assertThat(used.value().connection().fencingToken())
                .isEqualTo(sources.findActive(workspace.getId()).orElseThrow().fencingToken());
        assertThat(used.value().token()).isEqualTo(new BearerToken(TOKEN, null));
        assertThat(used.value().toString()).doesNotContain(TOKEN);
    }

    @Test
    void shouldAcceptAGrantOnlyUntilTheTokenIsReplaced() {
        var workspace = workspace("source-grant");
        var gitlab = gitLab(workspace);
        var grant = sources.findActive(workspace.getId()).orElseThrow().fencingToken();
        assertThat(sources.isCurrent(workspace.getId(), grant)).isTrue();

        jdbc.update(
                "UPDATE connection SET credentials_generation = credentials_generation + 1 WHERE id = ?",
                gitlab.getId());

        assertThat(sources.isCurrent(workspace.getId(), grant)).isFalse();
        assertThat(sources.findActive(workspace.getId()).orElseThrow().fencingToken())
                .isNotEqualTo(grant);
    }

    @Test
    void shouldReadAGitHubAppWithoutItsStoredCredential() {
        Workspace workspace = workspace("source-app");
        connectActivitySource(workspace, ensureGitHubProvider());
        // An App connection's stored blob is installation identity: these reads must not decrypt it at all.
        jdbc.update(
                "UPDATE connection SET credentials_encrypted = ?, credentials_key_version = 1 WHERE workspace_id = ?",
                new byte[] {1, 2, 3},
                workspace.getId());

        var read = WorkFixtures.inWorkspace(
                workspace.getId(),
                () -> reads.measure(() -> credentials
                        .find(workspace.getId(), IntegrationKind.GITHUB, ConnectionPurpose.WORK)
                        .orElseThrow()));

        assertThat(read.value().connection().config().sourceAccess())
                .contains(new SourceAccess(
                        AuthMode.INSTALLATION_APP, ServerAddress.of("https://github.com"), workspace.getId()));
        assertThat(read.value().token()).isNull();
        assertThat(read.cost().statements()).isEqualTo(2);
    }

    @Test
    void shouldNeverAnswerWithTheStoredCredential() {
        Workspace workspace = workspace("source-secret");
        long id = gitLab(workspace).getId();

        var answers = new ArrayList<Object>();
        var read = WorkFixtures.inWorkspace(
                workspace.getId(),
                () -> reads.measure(() -> {
                    answers.add(sources.findActive(workspace.getId()).orElseThrow());
                    answers.add(sources.findForRequests(workspace.getId()).orElseThrow());
                    answers.add(recorded.find(workspace.getId(), id).orElseThrow());
                    answers.addAll(recorded.findAll(workspace.getId()));
                    answers.add(recorded.findLastActive(workspace.getId()).orElseThrow());
                    return answers;
                }));

        assertThat(read.value())
                .hasSize(5)
                .allSatisfy(answer -> assertThat(answer)
                        .usingRecursiveAssertion()
                        .allFieldsSatisfy(value -> !(value instanceof CredentialBundle)
                                && !(value instanceof String text && text.contains(TOKEN))));
    }

    @Test
    void shouldSaySinceWhenTheConnectionIsActive() {
        Workspace workspace = workspace("source-since");
        long id = gitLab(workspace).getId();
        jdbc.update("UPDATE connection SET activated_at = '2026-03-01T00:00:00Z' WHERE id = ?", id);

        assertThat(sources.findActive(workspace.getId()).orElseThrow().since()).isEqualTo("2026-03-01T00:00:00Z");
    }

    @Test
    void shouldKeepInstallationHistorySeparateAcrossWorkspaces() {
        Workspace first = workspace("installation-first");
        Workspace second = workspace("installation-second");
        long installation = first.getId() + 1_000_000_000L;
        var ended = installation(first, installation, ConnectionState.DISCONNECTED);
        var active = installation(second, installation, ConnectionState.ACTIVE);
        assertThat(recorded.find(first.getId(), ended.getId())).isPresent();
        assertThat(recorded.find(second.getId(), ended.getId())).isEmpty();
        assertThat(recorded.find(first.getId(), active.getId())).isEmpty();
        assertThat(recorded.find(second.getId(), active.getId())).isPresent();
    }

    @Test
    void shouldReadTheServerInOneQueryWhenTheTokenIsUnreadable() {
        Workspace workspace = workspace("source-server");
        unreadable(gitLab(workspace));

        var read = WorkFixtures.inWorkspace(
                workspace.getId(),
                () -> reads.measure(() -> sources.findActive(workspace.getId()).orElseThrow()));

        assertThat(read.value().serverUrl()).isEqualTo(GITLAB);
        assertThat(read.cost().statements()).isEqualTo(1);
    }

    @Test
    void shouldLeaveTheCallersTransactionUsableWhenItGetsNoToken() {
        Workspace workspace = workspace("source-unreadable");
        unreadable(gitLab(workspace));

        fixtureSql.transactionsOf(workspace.getId()).executeWithoutResult(status -> {
            assertThatThrownBy(() -> credentialOf(workspace)).isInstanceOf(CredentialUnreadableException.class);
            var ended = sources.findActive(workspace.getId()).orElseThrow().fencingToken();
            assertThatThrownBy(() -> credentials.follow(
                            workspace.getId(),
                            IntegrationKind.GITLAB,
                            ended.connectionId(),
                            ended.lifecycleGeneration() - 1,
                            ConnectionPurpose.WORK))
                    .isInstanceOf(ConnectionEndedException.class);
            assertThatThrownBy(() -> connectionStatus.hasToken(workspace.getId(), IntegrationKind.GITLAB))
                    .isInstanceOf(CredentialUnreadableException.class);
            assertThat(status.isRollbackOnly()).isFalse();
        });
    }

    @Test
    void shouldGiveNoTokenToASuspendedWorkspaceAndStillNameItsConnection() {
        Workspace workspace = workspace("source-suspended");
        // An unreadable token shows that the refusal comes before the decryption.
        unreadable(gitLab(workspace));
        var grant = sources.findActive(workspace.getId()).orElseThrow().fencingToken();
        workspace.suspend();
        workspaces.saveAndFlush(workspace);

        assertThat(credentialOf(workspace)).isEmpty();
        assertThat(credentials.find(workspace.getId(), IntegrationKind.GITLAB, ConnectionPurpose.RESTORE_READBACK))
                .isEmpty();
        assertThat(sources.isCurrent(workspace.getId(), grant)).isFalse();
        assertThat(sources.findActive(workspace.getId())).isPresent();
    }

    /** The conversation, the sync of a channel and the sync of a collection each ask for these tokens. */
    @Test
    void shouldGiveTheTokensOfSlackAndOutlineWhileGitHubSuspendsTheApp() {
        Workspace workspace = workspace("source-github-suspended");
        connectActivitySource(workspace, ensureGitHubProvider());
        for (var config : List.of(
                new SlackConfig("T" + workspace.getId(), "Slack"),
                new OutlineConfig("https://docs.example.test", "team-" + workspace.getId()))) {
            var connection = config instanceof SlackConfig slack
                    ? ConnectionFixtures.slack(workspace.getId(), slack)
                    : new Connection(workspace.getId(), config.kind(), config);
            connection.setCredentials(new BearerToken("stored-token", null), converter);
            ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
            connections.saveAndFlush(connection);
        }
        var github = connections
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        ConnectionFixtures.report(github, ConnectionProblemType.PROVIDER_SUSPENDED, Instant.now());
        connections.saveAndFlush(github);

        assertThat(sources.findForRequests(workspace.getId())).isEmpty();
        assertThat(credentials.find(workspace.getId(), IntegrationKind.SLACK, ConnectionPurpose.WORK))
                .isPresent();
        assertThat(credentials.find(workspace.getId(), IntegrationKind.OUTLINE, ConnectionPurpose.WORK))
                .isPresent();
    }

    @Test
    void shouldFindAConnectionOnlyInItsWorkspace() {
        Workspace mine = workspace("source-mine");
        Workspace other = workspace("source-other");
        long gitlab = gitLab(other).getId();

        assertThat(sources.findActive(mine.getId())).isEmpty();
        assertThat(sources.findActive(mine.getId(), gitlab)).isEmpty();
        assertThat(connectionStatus.hasToken(mine.getId(), gitlab)).isFalse();
        assertThat(connectionStatus.hasToken(other.getId(), gitlab)).isTrue();
        assertThat(recorded.find(mine.getId(), gitlab)).isEmpty();
        assertThat(credentialOf(mine)).isEmpty();
        assertThat(sources.findActive(other.getId()).orElseThrow().connectionId())
                .isEqualTo(gitlab);
        assertThat(recorded.find(other.getId(), gitlab)).isPresent();
    }

    @Test
    void shouldFindADisconnectedConnectionOnlyInTheRecord() {
        Workspace workspace = workspace("source-ended");
        Connection ended = gitLab(workspace);
        ConnectionFixtures.reachState(ended, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(ended);

        assertThat(sources.findActive(workspace.getId())).isEmpty();
        assertThat(credentialOf(workspace)).isEmpty();
        assertThat(sources.findActive(workspace.getId(), ended.getId())).isEmpty();
        assertThat(connectionStatus.hasToken(workspace.getId(), ended.getId())).isFalse();
        var found = recorded.find(workspace.getId(), ended.getId()).orElseThrow();
        assertThat(found.state()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(recorded.findAll(workspace.getId())).containsExactly(found);
    }

    @Test
    void shouldNameTheConnectionActivatedLastWhenAllAreDisconnected() {
        Workspace workspace = workspace("source-last");
        Connection first = gitLab(workspace);
        ConnectionFixtures.reachState(first, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(first);
        connectActivitySource(workspace, ensureGitHubProvider());
        long gitHub = sources.findActive(workspace.getId()).orElseThrow().connectionId();
        jdbc.update("UPDATE connection SET state = 'DISCONNECTED' WHERE id = ?", gitHub);
        jdbc.update("UPDATE connection SET activated_at = now() WHERE id = ?", first.getId());
        jdbc.update("UPDATE connection SET activated_at = now() - interval '1 day' WHERE id = ?", gitHub);
        assertThat(recorded.findLastActive(workspace.getId()).orElseThrow().connectionId())
                .isEqualTo(first.getId());

        jdbc.update("UPDATE connection SET activated_at = NULL WHERE id = ?", first.getId());
        assertThat(recorded.findLastActive(workspace.getId()).orElseThrow().connectionId())
                .isEqualTo(gitHub);

        jdbc.update("UPDATE connection SET state = 'ACTIVE' WHERE id = ?", first.getId());
        assertThat(recorded.findLastActive(workspace.getId()).orElseThrow().connectionId())
                .isEqualTo(first.getId());
        assertThat(recorded.findLastActive(workspace("source-never").getId())).isEmpty();
    }

    @Test
    void shouldFindNoSourceForAToolThatHoldsNoCode() {
        Workspace workspace = workspace("source-docs");
        var outline = new Connection(
                workspace.getId(),
                IntegrationKind.OUTLINE,
                new OutlineConfig("https://docs.example.test", "team-" + workspace.getId()));
        ConnectionFixtures.reachState(outline, ConnectionState.ACTIVE);
        long id = connections.saveAndFlush(outline).getId();

        assertThat(sources.findActive(workspace.getId())).isEmpty();
        assertThat(recorded.find(workspace.getId(), id)).isEmpty();
    }

    private Connection installation(Workspace workspace, long installationId, ConnectionState state) {
        var gitHub =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(installationId, null));
        ConnectionFixtures.reachState(gitHub, state);
        return connections.saveAndFlush(gitHub);
    }

    private Connection gitLab(Workspace workspace) {
        Connection gitlab =
                new Connection(workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(GITLAB, 7L, null));
        gitlab.setCredentials(new BearerToken(TOKEN, null), converter);
        ConnectionFixtures.reachState(gitlab, ConnectionState.ACTIVE);
        return connections.saveAndFlush(gitlab);
    }

    private Optional<StoredCredential> credentialOf(Workspace workspace) {
        return credentials.find(workspace.getId(), IntegrationKind.GITLAB, ConnectionPurpose.WORK);
    }

    private void unreadable(Connection connection) {
        jdbc.update(
                "UPDATE connection SET credentials_encrypted = ?, credentials_key_version = 1 WHERE id = ?",
                new byte[] {1, 2, 3},
                connection.getId());
    }

    private Workspace workspace(String prefix) {
        String suffix = Long.toString(System.nanoTime());
        return createWorkspace(
                prefix + "-" + suffix,
                "Source",
                prefix + "-org-" + suffix,
                AccountType.ORG,
                persistUser(prefix + "-owner-" + suffix));
    }
}
