package de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemChangedEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.connections.connection.TokenInUseException;
import de.tum.cit.aet.hephaestus.connections.connection.TokenRenewer;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.sync.GitLabScopeSync;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.metrics.WorkspaceMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;

/** What holds a renewal back, or stops at one connection, for the tokens of the whole instance. */
@Isolated("Silent Mode, the public address and the list of every connection belong to the instance")
class HeldTokenRenewalIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private ConnectionRepository repository;

    @Autowired
    private ConnectionService connections;

    @Autowired
    private ReplaceToken tokenReplacement;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TokenRenewer tokens;

    @Autowired
    private GitLabTokenRenewal renewal;

    @Autowired
    private ConnectionProblemRecorder problems;

    // The GitLab client publishes a change on the thread that observes the answer, before the call returns
    // (testing.mdx § Flaky tests).
    @Autowired
    private SharedEventRecorder recorder;

    @Autowired
    private SyncTargetProvider syncTargets;

    @Autowired
    private GitLabScopeSync scopeSync;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private GitLabTokenRotationClient rotation;

    @Autowired
    private PublicApiUrls publicApiUrls;

    /** The GitLab server of this test: a token belongs to one connection of a server. */
    private final String server = "https://" + Unique.name("gitlab") + ".example.test";

    @AfterEach
    void forgetTheAnswersOfGitLab() {
        reset(rotation);
        jdbc.update("UPDATE instance_settings SET silent_mode_engaged = true WHERE id = 1");
    }

    // A missing row reads as silent mode on and as no public address. Each of them holds rotation back.
    @BeforeEach
    void permitRotation() {
        PublicAddressRows.belongTo(jdbc, publicApiUrls);
        jdbc.update("UPDATE instance_settings SET silent_mode_engaged = false WHERE id = 1");
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldPauseEverySyncOfARefusedCredentialUntilItIsReplaced(CapturedOutput output) {
        var connection = connection("refused");
        long workspace = connection.getWorkspaceId();
        assertThat(syncTargets.getSyncSession(workspace, IntegrationKind.GITLAB))
                .isPresent();
        double pausedBefore = paused();

        problems.observeCredential(IntegrationKind.GITLAB, workspace, "refused", true);
        problems.observeCredential(IntegrationKind.GITLAB, workspace, "refused", true);

        assertThat(syncTargets.getSyncSessions(IntegrationKind.GITLAB))
                .extracting(SyncSession::scopeId)
                .doesNotContain(workspace);
        // The list also pauses what earlier tests left with a refused credential.
        double pausedAfterTheList = paused();
        assertThat(pausedAfterTheList).isGreaterThan(pausedBefore);
        assertThat(syncTargets.getSyncSession(workspace, IntegrationKind.GITLAB))
                .isEmpty();
        assertThat(syncTargets.isScopeActiveForSync(workspace)).isFalse();
        // A manual sync is refused before any GitLab call, with the reason in its message.
        assertThatThrownBy(() -> scopeSync.syncWorkspaceNow(workspace, mock(), SyncJobType.RECONCILIATION))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("refused its credential");
        assertThat(paused() - pausedAfterTheList).isEqualTo(2);
        String refused = "Integration credential refused: workspaceId=" + workspace + ",";
        assertThat(output.getOut().split(Pattern.quote(refused), -1)).hasSize(2);

        ConnectionFixtures.storeToken(tokenReplacement, repository, workspace, IntegrationKind.GITLAB, "replacement");

        assertThat(syncTargets.getSyncSession(workspace, IntegrationKind.GITLAB))
                .isPresent();
        assertThat(syncTargets.isScopeActiveForSync(workspace)).isTrue();
        assertThat(output).contains("Integration credential accepted again: workspaceId=" + workspace + ",");

        // GitLab accepted the replacement before it was stored. A later refusal of it is a new incident.
        problems.observeCredential(IntegrationKind.GITLAB, workspace, "replacement", true);
        problems.observeCredential(IntegrationKind.GITLAB, workspace, "replacement", false);
        assertThat(changes(connection))
                .extracting(ConnectionProblemChangedEvent::recovered)
                .containsExactly(false, true, false, true);
    }

    private static GitLabTokenRotationClient.Credentials forWorkspace(long workspaceId) {
        return argThat(credentials -> credentials != null && credentials.workspaceId() == workspaceId);
    }

    private double paused() {
        var counter = meters.find(WorkspaceMetrics.WORKSPACE_SYNC_PAUSED)
                .tags("kind", "gitlab", "reason", "credential_revoked")
                .counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    void shouldRotateOnlyAfterTheDatabaseBelongsToThisAddressWhenSilentModeIsOff() {
        var connection = connection("moved");
        long workspace = connection.getWorkspaceId();
        var expiry = LocalDate.now(ZoneOffset.UTC).plusDays(2);
        when(rotation.probe(forWorkspace(workspace)))
                .thenReturn(new GitLabTokenRotationClient.TokenInfo(1, 93L, expiry));
        when(rotation.rotateToken(forWorkspace(workspace), any()))
                .thenReturn(new GitLabTokenRotationClient.RotatedToken("rotated-secret", expiry.plusDays(90)));
        PublicAddressRows.store(jdbc, "https://old.example.org");

        tokens.check(workspace, renewal);

        verify(rotation, never()).rotateToken(any(), any());

        PublicAddressRows.belongTo(jdbc, publicApiUrls);
        tokens.check(workspace, renewal);

        verify(rotation).rotateToken(forWorkspace(workspace), any());
    }

    @Test
    void shouldHoldBackRotationAndShowTheTokenAsExpiringWhenSilentModeIsOn() {
        var connection = connection("restore-clone");
        long workspace = connection.getWorkspaceId();
        when(rotation.probe(forWorkspace(workspace)))
                .thenReturn(new GitLabTokenRotationClient.TokenInfo(
                        1, 93L, LocalDate.now(ZoneOffset.UTC).plusDays(2)));
        jdbc.update("UPDATE instance_settings SET silent_mode_engaged = true WHERE id = 1");
        tokens.check(workspace, renewal);
        verify(rotation, never()).rotateToken(any(), any());
        assertThat(connections
                        .findActiveBearerToken(workspace, IntegrationKind.GITLAB)
                        .orElseThrow()
                        .token())
                .isEqualTo("restore-clone");
        assertThat(ConnectionFixtures.problemsOf(current(connection)))
                .containsExactly(ConnectionProblemType.CREDENTIAL_EXPIRING);
        assertThat(audits(connection, "PAT_ROTATED")).isEmpty();
        assertThat(audits(connection, "GITLAB_TOKEN_ROTATION_UNCERTAIN")).isEmpty();
    }

    private List<@Nullable String> audits(Connection connection, String eventType) {
        return jdbc.queryForList(
                "select detail from connection_audit where connection_id = ? and workspace_id = ? and event_type = ?",
                String.class,
                connection.getId(),
                connection.getWorkspaceId(),
                eventType);
    }

    /** One row that nobody can load must not stop the tokens of the other workspaces. */
    @Test
    void shouldRenewAndStoreTheOtherTokensWhenTheSettingsOfOneConnectionCannotBeRead() {
        var broken = connection("broken");
        var renewed = connection("renewed");
        var replaced = connection("replaced");
        when(rotation.probe(any()))
                .thenReturn(new GitLabTokenRotationClient.TokenInfo(
                        1, 93L, LocalDate.now(ZoneOffset.UTC).plusDays(2)));
        when(rotation.rotateToken(forWorkspace(renewed.getWorkspaceId()), any()))
                .thenReturn(new GitLabTokenRotationClient.RotatedToken(
                        "renewed-next", LocalDate.now(ZoneOffset.UTC).plusDays(90)));
        jdbc.update(
                "UPDATE connection SET config = config || '{\"tokenMetadata\": \"broken\"}' WHERE id = ?",
                broken.getId());
        try {
            assertThatThrownBy(() -> current(broken)).isInstanceOf(RuntimeException.class);

            tokens.check(renewed.getWorkspaceId(), renewal);
            replace(replaced, "replaced-next");

            assertThat(tokenOf(renewed)).isEqualTo("renewed-next");
            assertThat(tokenOf(replaced)).isEqualTo("replaced-next");
            assertThatThrownBy(() -> replace(replaced, "broken")).isInstanceOf(TokenInUseException.class);
        } finally {
            jdbc.update("UPDATE connection SET config = config - 'tokenMetadata' WHERE id = ?", broken.getId());
        }
    }

    private void replace(Connection connection, String token) {
        ConnectionFixtures.storeToken(
                tokenReplacement, repository, connection.getWorkspaceId(), IntegrationKind.GITLAB, token);
    }

    private String tokenOf(Connection connection) {
        return connections
                .findActiveBearerToken(connection.getWorkspaceId(), IntegrationKind.GITLAB)
                .orElseThrow()
                .token();
    }

    private Connection connection(String token) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("token-" + UUID.randomUUID()));
        var connection = new Connection(workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(server, 42L, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection = repository.save(connection);
        ConnectionFixtures.storeToken(tokenReplacement, repository, workspace.getId(), IntegrationKind.GITLAB, token);
        return connection;
    }

    private Connection current(Connection connection) {
        return repository
                .findByIdAndWorkspaceId(connection.getId(), connection.getWorkspaceId())
                .orElseThrow();
    }

    private List<ConnectionProblemChangedEvent> changes(Connection connection) {
        return recorder.of(
                ConnectionProblemChangedEvent.class, ConnectionProblemChangedEvent::connectionId, connection.getId());
    }
}
