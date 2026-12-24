package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.StoredCredentials.StoredCredential;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Every provider call asks which connection it uses, so each answer is one read. A question about the settings alone
 * reads no credential, so an unreadable token cannot break it.
 */
class SourceConnectionsIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String GITLAB = "https://gitlab.example.com";

    @Autowired
    private SourceConnections sources;

    @Autowired
    private StoredCredentials credentials;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private PlatformTransactionManager transactions;

    private final String storedToken = Unique.name("glpat-stored-token");

    @Test
    void shouldReadTheConnectionAndItsTokenInTwoReadsWithoutPrintingTheToken() {
        var workspace = workspace("source-token");
        var gitlab = gitLab(workspace);

        var used = reads.measure(() -> credentialOf(workspace).orElseThrow());
        var restored = reads.measure(() -> credentials
                .find(workspace.getId(), IntegrationKind.GITLAB, ConnectionPurpose.RESTORE_READBACK)
                .orElseThrow());

        assertThat(used.cost().statements()).isEqualTo(2);
        assertThat(restored.cost().statements()).isEqualTo(2);
        assertThat(used.value()).isEqualTo(restored.value());
        assertThat(used.value().connection().id()).isEqualTo(gitlab.getId());
        assertThat(used.value().connection().fencingToken())
                .isEqualTo(sources.findActive(workspace.getId()).orElseThrow().fencingToken());
        assertThat(used.value().token()).isEqualTo(new BearerToken(storedToken, null));
        assertThat(used.value().toString()).doesNotContain(storedToken);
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

        var read = reads.measure(() -> credentials
                .find(workspace.getId(), IntegrationKind.GITHUB, ConnectionPurpose.WORK)
                .orElseThrow());

        assertThat(read.value().connection().config().sourceAccess())
                .contains(new SourceAccess(AuthMode.INSTALLATION_APP, "https://github.com", workspace.getId()));
        assertThat(read.value().token()).isNull();
        assertThat(read.cost().statements()).isEqualTo(2);
    }

    @Test
    void shouldReadTheServerInOneQueryWhenTheTokenIsUnreadable() {
        Workspace workspace = workspace("source-server");
        unreadable(gitLab(workspace));

        var read = reads.measure(() -> sources.findActive(workspace.getId()).orElseThrow());

        assertThat(read.value().serverUrl()).isEqualTo(GITLAB);
        assertThat(read.cost().statements()).isEqualTo(1);
    }

    @Test
    void shouldLeaveTheCallersTransactionUsableWhenItGetsNoToken() {
        Workspace workspace = workspace("source-unreadable");
        unreadable(gitLab(workspace));

        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            assertThatThrownBy(() -> credentialOf(workspace)).isInstanceOf(CredentialUnreadableException.class);
            var ended = sources.findActive(workspace.getId()).orElseThrow().fencingToken();
            assertThatThrownBy(() -> credentials.follow(
                            workspace.getId(),
                            IntegrationKind.GITLAB,
                            ended.connectionId(),
                            ended.lifecycleGeneration() - 1,
                            ConnectionPurpose.WORK))
                    .isInstanceOf(ConnectionEndedException.class);
            assertThatThrownBy(() -> sources.hasToken(workspace.getId(), IntegrationKind.GITLAB))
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

    @Test
    void shouldFindAConnectionOnlyInItsWorkspace() {
        Workspace mine = workspace("source-mine");
        Workspace other = workspace("source-other");
        long gitlab = gitLab(other).getId();

        assertThat(sources.findActive(mine.getId())).isEmpty();
        assertThat(sources.find(mine.getId(), gitlab)).isEmpty();
        assertThat(credentialOf(mine)).isEmpty();
        assertThat(sources.find(other.getId(), gitlab)).isEqualTo(sources.findActive(other.getId()));
    }

    @Test
    void shouldFindADisconnectedConnectionAndItsHealthOnlyById() {
        Workspace workspace = workspace("source-ended");
        Connection ended = gitLab(workspace);
        ConnectionFixtures.reachState(ended, ConnectionState.DISCONNECTED);
        ended.reportProblem(ConnectionProblemType.CREDENTIAL_REFUSED, Instant.now());
        connections.saveAndFlush(ended);

        assertThat(sources.findActive(workspace.getId())).isEmpty();
        assertThat(credentialOf(workspace)).isEmpty();
        var found = sources.find(workspace.getId(), ended.getId()).orElseThrow();
        assertThat(found.state()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(found.health().credentialRefused()).isTrue();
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
        assertThat(sources.findLastActive(workspace.getId()).orElseThrow().connectionId())
                .isEqualTo(first.getId());

        jdbc.update("UPDATE connection SET activated_at = NULL WHERE id = ?", first.getId());
        assertThat(sources.findLastActive(workspace.getId()).orElseThrow().connectionId())
                .isEqualTo(gitHub);

        jdbc.update("UPDATE connection SET state = 'ACTIVE' WHERE id = ?", first.getId());
        assertThat(sources.findLastActive(workspace.getId())).isEqualTo(sources.findActive(workspace.getId()));
        assertThat(sources.findLastActive(workspace("source-never").getId())).isEmpty();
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
        assertThat(sources.find(workspace.getId(), id)).isEmpty();
    }

    private Connection gitLab(Workspace workspace) {
        Connection gitlab =
                new Connection(workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(GITLAB, 7L, null));
        gitlab.setCredentials(new BearerToken(storedToken, null), converter);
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
