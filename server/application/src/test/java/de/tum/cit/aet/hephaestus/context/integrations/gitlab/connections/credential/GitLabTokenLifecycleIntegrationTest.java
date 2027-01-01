package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential;

import static de.tum.cit.aet.hephaestus.testconfig.InstanceWebhooksFixture.changesWhen;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionChangeLogWriter;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemChangedEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemService;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionUpkeep;
import de.tum.cit.aet.hephaestus.context.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.SharedTokens;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.TokenInUseException;
import de.tum.cit.aet.hephaestus.context.connections.connection.TokenRenewer;
import de.tum.cit.aet.hephaestus.context.connections.connection.WebhookRegistrar;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.GitLabScopeSync;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.context.queries.workspace.metrics.MonitoredRepositoryMetrics;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.platform.jobs.locks.ClusterLock;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

class GitLabTokenLifecycleIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private ConnectionRepository repository;

    @Autowired
    private ConnectionService connections;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ReplaceToken tokenReplacement;

    @Autowired
    private WebhookRegistrar registrar;

    @Autowired
    private InstanceWebhooks instanceWebhooks;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private SyncConnections storedConnections;

    @Autowired
    private Workspaces activeWorkspaces;

    @Autowired
    private TokenRenewer tokens;

    @Autowired
    private GitLabTokenRenewal renewal;

    @Autowired
    private SharedTokens sharedTokens;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private ConnectionProblemService problems;

    @Autowired
    private StoredCredentials sourceCredentials;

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
    private PlatformTransactionManager transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private ConnectionChangeLogWriter changeLogWriter;

    @Autowired
    private Clock clock;

    @Autowired
    private ClusterLock locks;

    @Autowired
    private AutowireCapableBeanFactory beans;

    @Autowired
    private GitLabTokenRotationClient rotation;

    @Autowired
    private PublicApiUrls publicApiUrls;

    // The base class empties both tables. Without their rows both changes and sends stop.
    // Each of them holds rotation back.
    @BeforeEach
    void permitRotation() {
        // The test calls these itself, also from other threads. The upkeep under test keeps its own beans.
        repository = fixtureSql.asCaller(repository);
        workspaces = fixtureSql.asCaller(workspaces);
        connections = fixtureSql.asCaller(connections);
        tokenReplacement = fixtureSql.asCaller(tokenReplacement);
        syncTargets = fixtureSql.asCaller(syncTargets);
        PublicAddressRows.belongTo(jdbc, publicApiUrls);
        SilentModeRows.turnOff(fixtureSql);
    }

    // The other tests of this application use the same client: neither their calls nor the answers here may cross over.
    @BeforeEach
    @AfterEach
    void forgetRotationAnswers() {
        reset(rotation);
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
        assertThat(syncTargets.getSyncSession(workspace, IntegrationKind.GITLAB))
                .isEmpty();
        assertThat(syncTargets.isScopeActiveForSync(workspace, IntegrationKind.GITLAB))
                .isFalse();
        // A manual sync is refused before any GitLab call, with the reason in its message.
        assertThatThrownBy(() -> scopeSync.syncWorkspaceNow(workspace, mock(), SyncJobType.RECONCILIATION))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("refused its credential");
        assertThat(paused() - pausedBefore).isEqualTo(3);
        String refused = "Integration credential refused: workspaceId=" + workspace + ",";
        assertThat(output.getOut().split(Pattern.quote(refused), -1)).hasSize(2);

        ConnectionFixtures.storeToken(tokenReplacement, repository, workspace, IntegrationKind.GITLAB, "replacement");

        assertThat(syncTargets.getSyncSession(workspace, IntegrationKind.GITLAB))
                .isPresent();
        assertThat(syncTargets.isScopeActiveForSync(workspace, IntegrationKind.GITLAB))
                .isTrue();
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
        var counter = meters.find(MonitoredRepositoryMetrics.WORKSPACE_SYNC_PAUSED)
                .tags("kind", "gitlab", "reason", "credential_revoked")
                .counter();
        return counter == null ? 0 : counter.count();
    }

    @UnboundEntryPoint
    @Test
    void shouldRotateAScheduledTokenAndKeepAnotherWorkspaceUnchanged() {
        var connection = connection("rotate");
        var other = connection("other");
        long workspace = connection.getWorkspaceId();
        var expiry = LocalDate.now(ZoneOffset.UTC).plusDays(2);
        var nextExpiry = LocalDate.now(ZoneOffset.UTC).plusDays(90);
        when(rotation.probe(forWorkspace(workspace)))
                .thenReturn(new GitLabTokenRotationClient.TokenInfo(1, 93L, expiry));
        when(rotation.rotateToken(forWorkspace(workspace), any()))
                .thenReturn(new GitLabTokenRotationClient.RotatedToken("rotated-secret", nextExpiry));
        when(rotation.probe(forWorkspace(other.getWorkspaceId())))
                .thenReturn(new GitLabTokenRotationClient.TokenInfo(2, 94L, null));
        when(rotation.belongsToProjectBot(forWorkspace(workspace))).thenReturn(true);
        checkEveryToken();
        assertThat(connections
                        .findActiveBearerToken(workspace, IntegrationKind.GITLAB)
                        .orElseThrow()
                        .token())
                .isEqualTo("rotated-secret");
        assertThat(connections
                        .findActiveConfig(workspace, IntegrationKind.GITLAB)
                        .orElseThrow()
                        .tokenMetadata())
                .isNotNull()
                .extracting(ConnectionConfig.TokenMetadata::expiresAt, ConnectionConfig.TokenMetadata::issuedToBot)
                .containsExactly(nextExpiry, true);
        assertThat(connections
                        .findActiveBearerToken(other.getWorkspaceId(), IntegrationKind.GITLAB)
                        .orElseThrow()
                        .token())
                .isEqualTo("other");
        assertThat(ConnectionFixtures.problemsOf(current(other))).isEmpty();
        verify(rotation, never()).rotateToken(forWorkspace(other.getWorkspaceId()), any());
        assertThat(audits(connection, "PAT_ROTATED"))
                .singleElement()
                .satisfies(detail ->
                        assertThat(detail).contains(nextExpiry.toString()).doesNotContain("rotated-secret"));
        assertThat(audits(other, "PAT_ROTATED")).isEmpty();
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
        SilentModeRows.turnOn(fixtureSql);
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

    @Test
    void shouldHoldBackRotationAndShowTheTokenAsExpiringWhenSilentModeCannotBeRead() {
        var connection = connection("unreadable-silent-mode");
        long workspace = connection.getWorkspaceId();
        when(rotation.probe(forWorkspace(workspace)))
                .thenReturn(new GitLabTokenRotationClient.TokenInfo(
                        1, 93L, LocalDate.now(ZoneOffset.UTC).plusDays(2)));
        SilentModeQuery silentMode = () -> {
            throw new IllegalStateException("database unavailable");
        };
        var unreadable = new TokenRenewer(
                connections,
                tokenReplacement,
                changeLogWriter,
                problems,
                sharedTokens,
                clock,
                locks,
                silentMode,
                changesWhen(() -> true),
                transactions);
        beans.autowireBean(unreadable);

        unreadable.check(workspace, renewal);

        verify(rotation, never()).rotateToken(any(), any());
        assertThat(ConnectionFixtures.problemsOf(current(connection)))
                .containsExactly(ConnectionProblemType.CREDENTIAL_EXPIRING);
        assertThat(audits(connection, "GITLAB_TOKEN_ROTATION_UNCERTAIN")).isEmpty();
    }

    @Test
    void shouldAnnounceRecoveryWhenAnAcceptedTokenReplacesAnExpiringOne() {
        var connection = connection("expiring");
        long workspace = connection.getWorkspaceId();
        var expiry = LocalDate.now(ZoneOffset.UTC).plusDays(2);
        when(rotation.probe(forWorkspace(workspace)))
                .thenReturn(new GitLabTokenRotationClient.TokenInfo(1, 93L, expiry));
        when(rotation.rotateToken(forWorkspace(workspace), any()))
                .thenThrow(new WebClientResponseException(403, "Forbidden", null, null, null));
        tokens.check(workspace, renewal);
        tokens.check(workspace, renewal);
        assertThat(ConnectionFixtures.problemsOf(current(connection)))
                .containsExactly(ConnectionProblemType.CREDENTIAL_EXPIRING);
        assertThat(changes(connection)).hasSize(1);
        assertThat(changes(connection).getFirst().recovered()).isFalse();
        ConnectionFixtures.storeToken(tokenReplacement, repository, workspace, IntegrationKind.GITLAB, "replacement");
        assertThat(ConnectionFixtures.problemsOf(current(connection))).isEmpty();
        assertThat(changes(connection))
                .extracting(ConnectionProblemChangedEvent::recovered)
                .containsExactly(false, true);
        assertThat(connections
                        .findActiveConfig(workspace, IntegrationKind.GITLAB)
                        .orElseThrow()
                        .tokenMetadata())
                .isNull();
    }

    @Test
    void shouldDegradeOnRest401RecoverOnSuccessfulCallAndIgnoreOldInFlightCredentials() {
        var connection = connection("refused");
        var other = connection("other");
        long workspace = connection.getWorkspaceId();
        assertThatThrownBy(() -> askForTheUser(workspace, HttpStatus.FORBIDDEN))
                .isInstanceOf(WebClientResponseException.Forbidden.class);
        assertThat(ConnectionFixtures.problemsOf(current(connection)))
                .as("a 403 on one resource says nothing about the token")
                .isEmpty();
        assertThatThrownBy(() -> askForTheUser(workspace, HttpStatus.UNAUTHORIZED))
                .isInstanceOf(WebClientResponseException.Unauthorized.class);
        problems.observeCredential(IntegrationKind.GITLAB, workspace, "refused", true);
        assertThat(ConnectionFixtures.problemsOf(current(connection)))
                .containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED);
        assertThat(changes(connection)).hasSize(1);
        assertThat(ConnectionFixtures.problemsOf(current(other))).isEmpty();
        askForTheUser(workspace, HttpStatus.OK);
        assertThat(ConnectionFixtures.problemsOf(current(connection))).isEmpty();
        problems.observeCredential(IntegrationKind.GITLAB, workspace, "refused", true);
        ConnectionFixtures.storeToken(tokenReplacement, repository, workspace, IntegrationKind.GITLAB, "replacement");
        problems.observeCredential(IntegrationKind.GITLAB, workspace, "refused", true);
        assertThat(ConnectionFixtures.problemsOf(current(connection))).isEmpty();
        assertThat(current(other).getProblemsRevision()).isZero();
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldRecordAnInspection401ButNotAMissingProviderResponseAsExpiry(CapturedOutput output) {
        var connection = connection("refused");
        long workspace = connection.getWorkspaceId();
        when(rotation.probe(forWorkspace(workspace)))
                .thenThrow(new WebClientResponseException(401, "Unauthorized", null, null, null));
        tokens.check(workspace, renewal);
        tokens.check(workspace, renewal);
        assertThat(ConnectionFixtures.problemsOf(current(connection)))
                .containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED);
        assertThat(changes(connection)).hasSize(1);
        verify(rotation, never()).rotateToken(forWorkspace(workspace), any());
        var other = connection("unavailable");
        when(rotation.probe(forWorkspace(other.getWorkspaceId())))
                .thenThrow(new WebClientResponseException(503, "Unavailable", null, null, null));
        tokens.check(other.getWorkspaceId(), renewal);
        assertThat(ConnectionFixtures.problemsOf(current(other))).isEmpty();
        assertThat(output)
                .contains("workspaceId=" + workspace + ", renewalAttempted=false, status=401")
                .contains("workspaceId=" + other.getWorkspaceId() + ", renewalAttempted=false, status=503");
    }

    @Test
    void shouldWarnWhenInspectionFailsForAKnownExpiringToken() {
        var connection = connection("known-expiry");
        long workspace = connection.getWorkspaceId();
        var expiry = LocalDate.now(ZoneOffset.UTC).plusDays(2);
        var stored = current(connection);
        var config = (GitLabConfig) stored.getConfig();
        stored.setConfig(config.withTokenMetadata(new ConnectionConfig.TokenMetadata(expiry, Instant.now(), null)));
        repository.saveAndFlush(stored);
        when(rotation.probe(forWorkspace(workspace)))
                .thenThrow(new WebClientResponseException(503, "Unavailable", null, null, null));
        tokens.check(workspace, renewal);
        tokens.check(workspace, renewal);
        assertThat(ConnectionFixtures.problemsOf(current(connection)))
                .containsExactly(ConnectionProblemType.CREDENTIAL_EXPIRING);
        assertThat(changes(connection)).hasSize(1);
        verify(rotation, never()).rotateToken(forWorkspace(workspace), any());
    }

    @Test
    void shouldDegradeOnGraphQlAuthenticationErrorsAndRecoverOnlyOnACleanGraphQlCall() {
        var connection = connection("graphql");
        long workspace = connection.getWorkspaceId();
        var body = new AtomicReference<>(
                "{\"errors\":[{\"message\":\"Invalid token\",\"extensions\":{\"type\":\"UNAUTHENTICATED\"}}]}");
        var provider = graphQl(workspace, body);
        provider.document("{ currentUser { id } }").execute().block();
        assertThat(ConnectionFixtures.problemsOf(current(connection)))
                .containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED);
        body.set("{\"errors\":[{\"message\":\"Repository unavailable\",\"extensions\":{\"code\":\"NOT_FOUND\"}}]}");
        provider.document("{ currentUser { id } }").execute().block();
        assertThat(ConnectionFixtures.problemsOf(current(connection)))
                .containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED);
        body.set("{\"data\":{\"currentUser\":{\"id\":\"gid://gitlab/User/1\"}}}");
        provider.document("{ currentUser { id } }").execute().block();
        assertThat(ConnectionFixtures.problemsOf(current(connection))).isEmpty();
        assertThat(changes(connection)).hasSize(2);
    }

    @Test
    void shouldKeepAValidTokenWhenGraphQlRefusesPermissionOnOneResource() {
        var connection = connection("permission");
        long workspace = connection.getWorkspaceId();
        var body = new AtomicReference<>(
                "{\"errors\":[{\"message\":\"Permission denied\",\"extensions\":{\"type\":\"UNAUTHORIZED\"}}]}");
        graphQl(workspace, body)
                .document("{ project(fullPath: \"group/private\") { id } }")
                .execute()
                .block();
        assertThat(ConnectionFixtures.problemsOf(current(connection))).isEmpty();
        assertThat(changes(connection)).isEmpty();
    }

    @Test
    void shouldRefuseAnAmbientTransactionBeforeStartingTokenHttp() {
        var connection = connection("ambient");
        new TransactionTemplate(transactions)
                .executeWithoutResult(
                        status -> assertThatThrownBy(() -> tokens.check(connection.getWorkspaceId(), renewal))
                                .isInstanceOf(IllegalStateException.class)
                                .hasMessageContaining("no active database transaction"));
        verify(rotation, never()).probe(any());
    }

    @Test
    void shouldReleaseTheConnectionBeforeHttpAndIgnoreAnAnswerForAReplacedToken() {
        var connection = connection("inspection-old");
        long workspace = connection.getWorkspaceId();
        when(rotation.probe(forWorkspace(workspace))).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            assertThat(((GitLabTokenRotationClient.Credentials) invocation.getArgument(0)).token())
                    .isEqualTo("inspection-old");
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                assertThat(jdbc.queryForObject(
                                "select id from connection where id = ? and workspace_id = ? for update nowait",
                                Long.class,
                                connection.getId(),
                                workspace))
                        .isEqualTo(connection.getId());
            });
            ConnectionFixtures.storeToken(
                    tokenReplacement, repository, workspace, IntegrationKind.GITLAB, "replacement");
            return new GitLabTokenRotationClient.TokenInfo(
                    1, 93L, LocalDate.now(ZoneOffset.UTC).plusDays(90));
        });
        tokens.check(workspace, renewal);
        assertThat(connections
                        .findActiveBearerToken(workspace, IntegrationKind.GITLAB)
                        .orElseThrow()
                        .token())
                .isEqualTo("replacement");
        assertThat(connections
                        .findActiveConfig(workspace, IntegrationKind.GITLAB)
                        .orElseThrow()
                        .tokenMetadata())
                .isNull();
        assertThat(ConnectionFixtures.problemsOf(current(connection))).isEmpty();
        verify(rotation, never()).rotateToken(any(), any());
    }

    @Test
    void shouldNotOverwriteAReplacementThatCommitsDuringRotationHttp() {
        var connection = connection("rotation-old");
        long workspace = connection.getWorkspaceId();
        when(rotation.probe(forWorkspace(workspace)))
                .thenReturn(new GitLabTokenRotationClient.TokenInfo(
                        1, 93L, LocalDate.now(ZoneOffset.UTC).plusDays(1)));
        when(rotation.rotateToken(forWorkspace(workspace), any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            ConnectionFixtures.storeToken(
                    tokenReplacement, repository, workspace, IntegrationKind.GITLAB, "replacement");
            return new GitLabTokenRotationClient.RotatedToken(
                    "stale-rotated-secret", LocalDate.now(ZoneOffset.UTC).plusDays(90));
        });
        tokens.check(workspace, renewal);
        assertThat(connections
                        .findActiveBearerToken(workspace, IntegrationKind.GITLAB)
                        .orElseThrow()
                        .token())
                .isEqualTo("replacement");
        assertThat(connections
                        .findActiveConfig(workspace, IntegrationKind.GITLAB)
                        .orElseThrow()
                        .tokenMetadata())
                .isNull();
        assertThat(ConnectionFixtures.problemsOf(current(connection))).isEmpty();
        assertThat(uncertainties(connection)).isEqualTo(1L);
        verify(rotation, times(1)).rotateToken(forWorkspace(workspace), any());
    }

    @Test
    void shouldStoreACompletedRotationDespiteAnUnrelatedWriteDuringThePost() {
        var connection = connection("unrelated-write-old");
        long workspace = connection.getWorkspaceId();
        when(rotation.probe(forWorkspace(workspace)))
                .thenReturn(new GitLabTokenRotationClient.TokenInfo(
                        1, 93L, LocalDate.now(ZoneOffset.UTC).plusDays(1)));
        when(rotation.rotateToken(forWorkspace(workspace), any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            new TransactionTemplate(transactions)
                    .executeWithoutResult(status -> repository
                            .findByIdAndWorkspaceId(connection.getId(), workspace)
                            .orElseThrow()
                            .setDisplayName("Changed during token rotation"));
            return new GitLabTokenRotationClient.RotatedToken(
                    "unrelated-write-rotated", LocalDate.now(ZoneOffset.UTC).plusDays(90));
        });
        tokens.check(workspace, renewal);
        assertThat(connections
                        .findActiveBearerToken(workspace, IntegrationKind.GITLAB)
                        .orElseThrow()
                        .token())
                .isEqualTo("unrelated-write-rotated");
        assertThat(current(connection).getDisplayName()).isEqualTo("Changed during token rotation");
        assertThat(ConnectionFixtures.problemsOf(current(connection))).isEmpty();
        assertThat(uncertainties(connection)).isZero();
        verify(rotation, times(1)).rotateToken(forWorkspace(workspace), any());
    }

    @Test
    void shouldRejectTheOldTokenAfterADisconnectAndReconnectDuringThePost() {
        var connection = connection("disconnected-old");
        long workspace = connection.getWorkspaceId();
        var before = current(connection);
        // The start of the connection looks at its new token too.
        when(rotation.probe(forWorkspace(workspace))).thenAnswer(invocation -> {
            var asked = ((GitLabTokenRotationClient.Credentials) invocation.getArgument(0)).token();
            return new GitLabTokenRotationClient.TokenInfo(
                    1,
                    93L,
                    asked.equals("disconnected-old")
                            ? LocalDate.now(ZoneOffset.UTC).plusDays(1)
                            : null);
        });
        when(rotation.rotateToken(forWorkspace(workspace), any())).thenAnswer(invocation -> {
            ConnectionFixtures.end(connectionLifecycle, current(connection));
            ConnectionFixtures.connect(connectionLifecycle, current(connection));
            ConnectionFixtures.storeToken(
                    tokenReplacement, repository, workspace, IntegrationKind.GITLAB, "reconnected");
            return new GitLabTokenRotationClient.RotatedToken(
                    "stale-rotated-secret", LocalDate.now(ZoneOffset.UTC).plusDays(90));
        });
        tokens.check(workspace, renewal);
        var after = current(connection);
        assertThat(after.getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(after.getLifecycleGeneration()).isGreaterThan(before.getLifecycleGeneration());
        assertThat(connections
                        .findActiveBearerToken(workspace, IntegrationKind.GITLAB)
                        .orElseThrow()
                        .token())
                .isEqualTo("reconnected");
        // The start and the new token also ask for a webhook, and GitLab confirms none here.
        assertThat(ConnectionFixtures.problemsOf(after))
                .doesNotContain(ConnectionProblemType.CREDENTIAL_EXPIRING, ConnectionProblemType.CREDENTIAL_REFUSED);
        assertThat(uncertainties(connection)).isEqualTo(1L);
        verify(rotation, times(1)).rotateToken(forWorkspace(workspace), any());
    }

    /** GitLab never got the request, or did not finish it. */
    @Test
    void shouldRenewOnceTheRequestOfAStoppedServerIsOverWhenGitLabStillAcceptsTheToken() {
        var connection = connection("before-stop");
        long workspace = connection.getWorkspaceId();
        stopDuringARenewal(connection);

        tokens.check(workspace, renewal);

        verify(rotation, times(1)).probe(forWorkspace(workspace));

        letTheRequestEnd(connection);
        doReturn(new GitLabTokenRotationClient.RotatedToken(
                        "after-stop", LocalDate.now(ZoneOffset.UTC).plusDays(90)))
                .when(rotation)
                .rotateToken(forWorkspace(workspace), any());
        tokens.check(workspace, renewal);

        verify(rotation, times(2)).probe(forWorkspace(workspace));
        verify(rotation, times(1)).rotateToken(forWorkspace(workspace), any());
        assertThat(renewalSentAt(connection)).isNull();

        tokens.check(workspace, renewal);

        assertThat(tokenOf(connection)).isEqualTo("after-stop");
        assertThat(renewalSentAt(connection)).isNull();
        assertThat(uncertainties(connection)).isZero();
    }

    /** GitLab renewed the token, and only the stopped server got the new one. */
    @Test
    void shouldReportTheRefusedTokenAndRecordTheLostRenewalOnceWhenAServerStoppedBeforeItStoredTheNewToken() {
        var connection = connection("lost");
        long workspace = connection.getWorkspaceId();
        stopDuringARenewal(connection);
        letTheRequestEnd(connection);
        doThrow(new WebClientResponseException(401, "Unauthorized", null, null, null))
                .when(rotation)
                .probe(forWorkspace(workspace));

        tokens.check(workspace, renewal);
        tokens.check(workspace, renewal);

        assertThat(ConnectionFixtures.problemsOf(current(connection)))
                .containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED);
        assertThat(uncertainties(connection)).isEqualTo(1L);
        assertThat(renewalSentAt(connection)).isNull();
        verify(rotation, times(1)).rotateToken(forWorkspace(workspace), any());
    }

    /** The error ends the check as a stop of the server does: the lock goes, and no result is stored. */
    private void stopDuringARenewal(Connection connection) {
        long workspace = connection.getWorkspaceId();
        when(rotation.probe(forWorkspace(workspace)))
                .thenReturn(new GitLabTokenRotationClient.TokenInfo(
                        1, 93L, LocalDate.now(ZoneOffset.UTC).plusDays(1)));
        when(rotation.rotateToken(forWorkspace(workspace), any())).thenAnswer(invocation -> {
            assertThat(renewalSentAt(connection))
                    .as("committed before the request")
                    .isNotNull();
            throw new ServerStopped();
        });
        assertThatThrownBy(() -> tokens.check(workspace, renewal)).isInstanceOf(ServerStopped.class);
    }

    private static final class ServerStopped extends Error {
        private static final long serialVersionUID = 1L;
    }

    private void letTheRequestEnd(Connection connection) {
        jdbc.update(
                "UPDATE connection SET credentials_renewal_sent_at = credentials_renewal_sent_at - interval '2 minutes'"
                        + " WHERE workspace_id = ? AND id = ?",
                connection.getWorkspaceId(),
                connection.getId());
    }

    private @Nullable Timestamp renewalSentAt(Connection connection) {
        return jdbc.queryForObject(
                "SELECT credentials_renewal_sent_at FROM connection WHERE workspace_id = ? AND id = ?",
                Timestamp.class,
                connection.getWorkspaceId(),
                connection.getId());
    }

    private long uncertainties(Connection connection) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM connection_audit WHERE workspace_id = ? AND connection_id = ? AND event_type = 'GITLAB_TOKEN_ROTATION_UNCERTAIN'",
                Long.class,
                connection.getWorkspaceId(),
                connection.getId()));
    }

    @Test
    void shouldLetOnlyOneCheckOfATokenRunWithoutHoldingATransaction() {
        var connection = connection("leased");
        long workspace = connection.getWorkspaceId();
        when(rotation.probe(forWorkspace(workspace))).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            // A second check cannot renew the same credential while the first request is in flight.
            tokens.check(workspace, renewal);
            return new GitLabTokenRotationClient.TokenInfo(1, 93L, null);
        });
        tokens.check(workspace, renewal);
        verify(rotation, times(1)).probe(forWorkspace(workspace));
        verify(rotation, never()).rotateToken(any(), any());
        assertThat(connections
                        .findActiveConfig(workspace, IntegrationKind.GITLAB)
                        .orElseThrow()
                        .tokenMetadata())
                .isNotNull();
    }

    @Test
    void shouldKeepAnotherServerFromCheckingWhileAStalledHolderIsAboutToRotate() throws Exception {
        var connection = connection("stalled-old");
        long workspace = connection.getWorkspaceId();
        when(rotation.probe(forWorkspace(workspace)))
                .thenReturn(new GitLabTokenRotationClient.TokenInfo(
                        1, 93L, LocalDate.now(ZoneOffset.UTC).plusDays(1)));
        when(rotation.rotateToken(forWorkspace(workspace), any())).thenAnswer(invocation -> {
            // A long stall outlives any time-based lease on this name. A check on another connection still cannot
            // start.
            jdbc.update(
                    "UPDATE shedlock SET lock_until = timezone('utc', CURRENT_TIMESTAMP) - INTERVAL '1 second' WHERE name = ?",
                    "gitlab-token-" + workspace);
            try (var successor = Executors.newSingleThreadExecutor()) {
                successor
                        .submit(() -> fixtureSql.asCaller(tokens).check(workspace, renewal))
                        .get(20, TimeUnit.SECONDS);
            }
            return new GitLabTokenRotationClient.RotatedToken(
                    "stalled-rotated", LocalDate.now(ZoneOffset.UTC).plusDays(90));
        });
        tokens.check(workspace, renewal);
        verify(rotation, times(1)).probe(forWorkspace(workspace));
        verify(rotation, times(1)).rotateToken(forWorkspace(workspace), any());
        assertThat(connections
                        .findActiveBearerToken(workspace, IntegrationKind.GITLAB)
                        .orElseThrow()
                        .token())
                .isEqualTo("stalled-rotated");
        assertThat(uncertainties(connection)).isZero();
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldRecordAnUncertainRotationWithoutRetryingOrExposingItsResponse(CapturedOutput output) {
        var connection = connection("uncertain-old");
        long workspace = connection.getWorkspaceId();
        when(rotation.probe(forWorkspace(workspace)))
                .thenReturn(new GitLabTokenRotationClient.TokenInfo(
                        1, 93L, LocalDate.now(ZoneOffset.UTC).plusDays(1)));
        when(rotation.rotateToken(forWorkspace(workspace), any()))
                .thenThrow(new IllegalStateException("secret-rotation-response"));
        tokens.check(workspace, renewal);
        verify(rotation, times(1)).rotateToken(forWorkspace(workspace), any());
        assertThat(ConnectionFixtures.problemsOf(current(connection)))
                .containsExactly(ConnectionProblemType.CREDENTIAL_EXPIRING);
        assertThat(connections
                        .findActiveConfig(workspace, IntegrationKind.GITLAB)
                        .orElseThrow()
                        .tokenMetadata())
                .isNotNull()
                .satisfies(metadata -> assertThat(metadata.expiresAt())
                        .isEqualTo(LocalDate.now(ZoneOffset.UTC).plusDays(1)));
        assertThat(jdbc.queryForList(
                        "select detail from connection_audit where connection_id = ? and workspace_id = ? and event_type = 'GITLAB_TOKEN_ROTATION_UNCERTAIN'",
                        String.class,
                        connection.getId(),
                        workspace))
                .singleElement()
                .satisfies(detail -> assertThat(detail)
                        .contains("Verify the token")
                        .doesNotContain("secret-rotation-response", "uncertain-old"));
        // GitLab can still work on the request, so not even a look follows at once.
        tokens.check(workspace, renewal);
        verify(rotation, times(1)).probe(forWorkspace(workspace));
        assertThat(output)
                .contains("workspaceId=" + workspace + ", renewalAttempted=true, status=-")
                .doesNotContain("secret-rotation-response", "uncertain-old");
    }

    @Test
    void shouldRefuseAStaleGrantBeforeChangingTheStoredToken() {
        var connection = connection("stale-fence");
        var stored = current(connection);
        long workspace = stored.getWorkspaceId();
        var stale = new ConnectionFencingToken(
                stored.getId(),
                IntegrationKind.GITLAB,
                stored.getLifecycleGeneration(),
                stored.getCredentialsGeneration() - 1);
        assertThat(tokenReplacement.replace(
                        workspace,
                        new BearerToken("late-result", null),
                        stale,
                        Cause.credentialReplaced(stored.getId(), null)))
                .isEmpty();
        assertThat(connections
                        .findActiveBearerToken(workspace, IntegrationKind.GITLAB)
                        .orElseThrow()
                        .token())
                .isEqualTo("stale-fence");
        assertThat(current(connection).getVersion()).isEqualTo(stored.getVersion());
    }

    private HttpGraphQlClient graphQl(long workspace, AtomicReference<String> body) {
        return gitlab(HttpStatus.OK, body::get).ofWorkspace(workspace).graphQl(Duration.ofSeconds(5));
    }

    private List<@Nullable String> audits(Connection connection, String eventType) {
        return jdbc.queryForList(
                "select detail from connection_audit where connection_id = ? and workspace_id = ? and event_type = ?",
                String.class,
                connection.getId(),
                connection.getWorkspaceId(),
                eventType);
    }

    private void askForTheUser(long workspace, HttpStatus answer) {
        gitlab(answer, () -> "{}").ofWorkspace(workspace).read(Duration.ofSeconds(5), String.class, "/user");
    }

    /** The client of the application with its record of refused tokens, over a GitLab with one answer. */
    private GitLabClient gitlab(HttpStatus status, Supplier<String> body) {
        return GitLabCallsFixture.over(
                sourceCredentials,
                problems,
                () -> WebClient.builder()
                        .exchangeFunction(request -> Mono.fromSupplier(() -> ClientResponse.create(status)
                                .header("Content-Type", "application/json")
                                .body(body.get())
                                .build())));
    }

    /** The upgrade leaves such a pair as it is. Neither token is renewed, because that would end it for the other. */
    @UnboundEntryPoint
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldKeepTwoWorkspacesWithOneTokenRunningUntilOneHasItsOwn(CapturedOutput output) {
        var first = connectionFromBeforeTheUpgrade("pair");
        var second = connectionFromBeforeTheUpgrade("pair");
        when(rotation.probe(any()))
                .thenReturn(new GitLabTokenRotationClient.TokenInfo(
                        1, 93L, LocalDate.now(ZoneOffset.UTC).plusDays(2)));

        checkEveryToken();

        verify(rotation, never()).rotateToken(any(), any());
        for (var connection : List.of(first, second)) {
            assertThat(ConnectionFixtures.problemsOf(current(connection)))
                    .containsExactlyInAnyOrder(
                            ConnectionProblemType.CREDENTIAL_SHARED, ConnectionProblemType.CREDENTIAL_EXPIRING);
            assertThat(syncTargets.getSyncSession(connection.getWorkspaceId(), IntegrationKind.GITLAB))
                    .isPresent();
            assertThat(tokenOf(connection)).isEqualTo("pair");
        }

        var third = connection("third");
        assertThatThrownBy(() -> replace(third, "pair")).isInstanceOf(TokenInUseException.class);
        assertThat(tokenOf(third)).isEqualTo("third");

        replace(first, "first-own");

        // The listener compares after the commit.
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(ConnectionFixtures.problemsOf(current(second)))
                        .containsExactly(ConnectionProblemType.CREDENTIAL_EXPIRING));
        assertThat(ConnectionFixtures.problemsOf(current(first))).isEmpty();
        when(rotation.rotateToken(forWorkspace(second.getWorkspaceId()), any()))
                .thenReturn(new GitLabTokenRotationClient.RotatedToken(
                        "second-renewed", LocalDate.now(ZoneOffset.UTC).plusDays(90)));
        fixtureSql.asCaller(tokens).check(second.getWorkspaceId(), renewal);
        assertThat(tokenOf(second)).isEqualTo("second-renewed");
        assertThat(output)
                .contains("Token renewal held back, because the workspace is not known as the only holder")
                .doesNotContain(ConnectionFixtures.digestOf("pair"));
    }

    @Test
    void shouldRenewATokenAgainWhenTheOtherWorkspaceDisconnected() {
        var first = connectionFromBeforeTheUpgrade("pair");
        var second = connectionFromBeforeTheUpgrade("pair");
        assertThat(sharedTokens.compare(IntegrationKind.GITLAB)).doesNotContain(first.getId(), second.getId());
        assertThat(ConnectionFixtures.problemsOf(current(second)))
                .containsExactly(ConnectionProblemType.CREDENTIAL_SHARED);

        ConnectionFixtures.end(connectionLifecycle, current(first));

        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(ConnectionFixtures.problemsOf(current(second)))
                        .isEmpty());
        assertThat(current(second).isOnlyTokenHolder()).isTrue();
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

    @Test
    void shouldGiveATokenToOneOfTwoWorkspacesThatStoreItAtOnce() throws Exception {
        var winner = connection("winner");
        var loser = connection("loser");
        var storing =
                HeldTransaction.holdIn(new TransactionTemplate(transactions), jdbc, () -> replace(winner, "same"));

        // The second one sees no holder yet, so the index decides.
        var second = CompletableFuture.runAsync(() -> replace(loser, "same"));
        storing.commitAfter(second, () -> assertThat(second.isDone()).isFalse());

        assertThatThrownBy(() -> second.get(20, TimeUnit.SECONDS)).hasCauseInstanceOf(TokenInUseException.class);
        assertThat(tokenOf(winner)).isEqualTo("same");
        assertThat(tokenOf(loser)).isEqualTo("loser");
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

    /** The previous release stored the token, and it named none. */
    private Connection connectionFromBeforeTheUpgrade(String token) {
        var connection = current(connection("before-" + UUID.randomUUID()));
        connection.setCredentials(new BearerToken(token, null), converter);
        ConnectionFixtures.forgetToken(connection);
        return repository.saveAndFlush(connection);
    }

    /** The part of the upkeep that looks at every token. */
    private void checkEveryToken() {
        var upkeep = new ConnectionUpkeep(
                List.of(renewal),
                List.of(),
                tokens,
                sharedTokens,
                registrar,
                problems,
                storedConnections,
                activeWorkspaces,
                instanceWebhooks);
        // The upkeep binds each active organization before it checks the tokens.
        fixtureSql.first().bind().run(upkeep::checkAll);
    }

    private Connection connection(String token) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("token-" + UUID.randomUUID()));
        var connection = new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.example.test", 42L, null));
        ConnectionFixtures.confirmRoot(
                connection,
                new Connection.Root(42L, AccountType.ORG, Objects.requireNonNull(workspace.getAccountLogin()), null));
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
