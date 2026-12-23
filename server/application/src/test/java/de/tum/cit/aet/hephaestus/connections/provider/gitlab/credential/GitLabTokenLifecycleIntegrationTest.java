package de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionChangeLogWriter;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemChangedEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.connections.connection.SharedTokens;
import de.tum.cit.aet.hephaestus.connections.connection.TokenInUseException;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.SilentModeQuery;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebClients;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookService;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookProperties;
import de.tum.cit.aet.hephaestus.platform.locks.ClusterLock;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.common.ProviderGraphQlClientFactory;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabRateLimitTracker;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabTokenService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabTokenService.ServerAccess;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.credentials.GitLabCredentialHealthFilter;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.sync.GitLabScopeSync;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.metrics.WorkspaceMetrics;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import io.micrometer.core.instrument.MeterRegistry;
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
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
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
    private ConnectionQueries queries;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ActiveWorkspaceIds activeWorkspaces;

    @Autowired
    private GitLabTokenLifecycleService lifecycle;

    @Autowired
    private SharedTokens sharedTokens;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private GitLabCredentialHealth health;

    @Autowired
    private GitLabCredentialHealthFilter filter;

    @Autowired
    private GitLabWebhookService webhooks;

    // The credential health filter publishes a change on the reactor thread that answers the call, before the call
    // returns (testing.mdx § Flaky tests).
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
    private JdbcTemplate jdbc;

    @Autowired
    private ConnectionChangeLogWriter changeLogWriter;

    @Autowired
    private WebhookProperties webhookProperties;

    @Autowired
    private Clock clock;

    @Autowired
    private ClusterLock locks;

    @Autowired
    private AutowireCapableBeanFactory beans;

    @MockitoBean
    private GitLabTokenRotationClient rotation;

    @Autowired
    private PublicApiUrls publicApiUrls;

    // The base class empties instance_settings. A missing row reads as silent mode on and as no public address.
    // Each of them holds rotation back.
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

        health.observe(workspace, "refused", true);
        health.observe(workspace, "refused", true);

        assertThat(syncTargets.getSyncSessions(IntegrationKind.GITLAB))
                .extracting(SyncSession::scopeId)
                .doesNotContain(workspace);
        assertThat(syncTargets.getSyncSession(workspace, IntegrationKind.GITLAB))
                .isEmpty();
        assertThat(syncTargets.isScopeActiveForSync(workspace)).isFalse();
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
        assertThat(syncTargets.isScopeActiveForSync(workspace)).isTrue();
        assertThat(output).contains("Integration credential accepted again: workspaceId=" + workspace + ",");

        // GitLab accepted the replacement before it was stored. A later refusal of it is a new incident.
        health.observe(workspace, "replacement", true);
        health.observe(workspace, "replacement", false);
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
        scheduler().rotateTokens();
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
                .extracting(ConnectionConfig.TokenMetadata::expiresAt)
                .isEqualTo(nextExpiry);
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

        lifecycle.check(workspace);

        verify(rotation, never()).rotateToken(any(), any());

        PublicAddressRows.belongTo(jdbc, publicApiUrls);
        lifecycle.check(workspace);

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
        lifecycle.check(workspace);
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
        var unreadable = new GitLabTokenLifecycleService(
                connections,
                tokenReplacement,
                changeLogWriter,
                rotation,
                health,
                sharedTokens,
                webhookProperties,
                clock,
                locks,
                silentMode,
                () -> true,
                transactions);
        beans.autowireBean(unreadable);

        unreadable.check(workspace);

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
        lifecycle.check(workspace);
        lifecycle.check(workspace);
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
        client(HttpStatus.FORBIDDEN)
                .get()
                .uri("https://gitlab.com/api/v4/projects/11")
                .header(HttpHeaders.AUTHORIZATION, "Bearer refused")
                .attribute(GitLabWebClients.SCOPE_ID_ATTRIBUTE, workspace)
                .exchangeToMono(response -> response.releaseBody())
                .block();
        assertThat(ConnectionFixtures.problemsOf(current(connection)))
                .as("a 403 on one project says nothing about the token")
                .isEmpty();
        var refused = client(HttpStatus.UNAUTHORIZED);
        refused.get()
                .uri("https://gitlab.com/api/v4/user")
                .header(HttpHeaders.AUTHORIZATION, "Bearer refused")
                .attribute(GitLabWebClients.SCOPE_ID_ATTRIBUTE, workspace)
                .exchangeToMono(response -> response.releaseBody())
                .block();
        health.observe(workspace, "refused", true);
        assertThat(ConnectionFixtures.problemsOf(current(connection)))
                .containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED);
        assertThat(changes(connection)).hasSize(1);
        assertThat(ConnectionFixtures.problemsOf(current(other))).isEmpty();
        var success = client(HttpStatus.OK);
        success.get()
                .uri("https://gitlab.com/api/v4/user")
                .header(HttpHeaders.AUTHORIZATION, "Bearer refused")
                .attribute(GitLabWebClients.SCOPE_ID_ATTRIBUTE, workspace)
                .exchangeToMono(response -> response.releaseBody())
                .block();
        assertThat(ConnectionFixtures.problemsOf(current(connection))).isEmpty();
        health.observe(workspace, "refused", true);
        ConnectionFixtures.storeToken(tokenReplacement, repository, workspace, IntegrationKind.GITLAB, "replacement");
        health.observe(workspace, "refused", true);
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
        lifecycle.check(workspace);
        lifecycle.check(workspace);
        assertThat(ConnectionFixtures.problemsOf(current(connection)))
                .containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED);
        assertThat(changes(connection)).hasSize(1);
        verify(rotation, never()).rotateToken(forWorkspace(workspace), any());
        var other = connection("unavailable");
        when(rotation.probe(forWorkspace(other.getWorkspaceId())))
                .thenThrow(new WebClientResponseException(503, "Unavailable", null, null, null));
        lifecycle.check(other.getWorkspaceId());
        assertThat(ConnectionFixtures.problemsOf(current(other))).isEmpty();
        assertThat(output)
                .contains("workspaceId=" + workspace + ", rotationAttempted=false, status=401")
                .contains("workspaceId=" + other.getWorkspaceId() + ", rotationAttempted=false, status=503");
    }

    @Test
    void shouldWarnWhenInspectionFailsForAKnownExpiringToken() {
        var connection = connection("known-expiry");
        long workspace = connection.getWorkspaceId();
        var expiry = LocalDate.now(ZoneOffset.UTC).plusDays(2);
        var stored = current(connection);
        var config = (GitLabConfig) stored.getConfig();
        stored.setConfig(config.withTokenMetadata(new ConnectionConfig.TokenMetadata(expiry, Instant.now())));
        repository.saveAndFlush(stored);
        when(rotation.probe(forWorkspace(workspace)))
                .thenThrow(new WebClientResponseException(503, "Unavailable", null, null, null));
        lifecycle.check(workspace);
        lifecycle.check(workspace);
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
        var provider = graphQl(workspace, "graphql", body);
        provider.forScope(workspace)
                .document("{ currentUser { id } }")
                .execute()
                .block();
        assertThat(ConnectionFixtures.problemsOf(current(connection)))
                .containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED);
        body.set("{\"errors\":[{\"message\":\"Repository unavailable\",\"extensions\":{\"code\":\"NOT_FOUND\"}}]}");
        provider.forScope(workspace)
                .document("{ currentUser { id } }")
                .execute()
                .block();
        assertThat(ConnectionFixtures.problemsOf(current(connection)))
                .containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED);
        body.set("{\"data\":{\"currentUser\":{\"id\":\"gid://gitlab/User/1\"}}}");
        provider.forScope(workspace)
                .document("{ currentUser { id } }")
                .execute()
                .block();
        assertThat(ConnectionFixtures.problemsOf(current(connection))).isEmpty();
        assertThat(changes(connection)).hasSize(2);
    }

    @Test
    void shouldKeepAValidTokenWhenGraphQlRefusesPermissionOnOneResource() {
        var connection = connection("permission");
        long workspace = connection.getWorkspaceId();
        var body = new AtomicReference<>(
                "{\"errors\":[{\"message\":\"Permission denied\",\"extensions\":{\"type\":\"UNAUTHORIZED\"}}]}");
        graphQl(workspace, "permission", body)
                .forScope(workspace)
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
                .executeWithoutResult(status -> assertThatThrownBy(() -> lifecycle.check(connection.getWorkspaceId()))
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
        lifecycle.check(workspace);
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
        lifecycle.check(workspace);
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
        lifecycle.check(workspace);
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
        when(rotation.probe(forWorkspace(workspace)))
                .thenReturn(new GitLabTokenRotationClient.TokenInfo(
                        1, 93L, LocalDate.now(ZoneOffset.UTC).plusDays(1)));
        when(rotation.rotateToken(forWorkspace(workspace), any())).thenAnswer(invocation -> {
            ConnectionFixtures.end(connectionLifecycle, current(connection));
            ConnectionFixtures.connect(connectionLifecycle, current(connection));
            ConnectionFixtures.storeToken(
                    tokenReplacement, repository, workspace, IntegrationKind.GITLAB, "reconnected");
            return new GitLabTokenRotationClient.RotatedToken(
                    "stale-rotated-secret", LocalDate.now(ZoneOffset.UTC).plusDays(90));
        });
        lifecycle.check(workspace);
        var after = current(connection);
        assertThat(after.getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(after.getLifecycleGeneration()).isGreaterThan(before.getLifecycleGeneration());
        assertThat(connections
                        .findActiveBearerToken(workspace, IntegrationKind.GITLAB)
                        .orElseThrow()
                        .token())
                .isEqualTo("reconnected");
        assertThat(ConnectionFixtures.problemsOf(after)).isEmpty();
        assertThat(uncertainties(connection)).isEqualTo(1L);
        verify(rotation, times(1)).rotateToken(forWorkspace(workspace), any());
    }

    private long uncertainties(Connection connection) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM connection_audit WHERE workspace_id = ? AND connection_id = ? AND event_type = 'GITLAB_TOKEN_ROTATION_UNCERTAIN'",
                Long.class,
                connection.getWorkspaceId(),
                connection.getId()));
    }

    @Test
    void shouldLockBothInitializationAndScheduledChecksWithoutHoldingATransaction() {
        var connection = connection("leased");
        long workspace = connection.getWorkspaceId();
        when(rotation.probe(forWorkspace(workspace))).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            // The second entry point cannot rotate the same credential while the first request is in flight.
            webhooks.rotateTokenIfNeeded(workspace);
            return new GitLabTokenRotationClient.TokenInfo(1, 93L, null);
        });
        lifecycle.check(workspace);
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
                successor.submit(() -> lifecycle.check(workspace)).get(20, TimeUnit.SECONDS);
            }
            return new GitLabTokenRotationClient.RotatedToken(
                    "stalled-rotated", LocalDate.now(ZoneOffset.UTC).plusDays(90));
        });
        lifecycle.check(workspace);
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
        lifecycle.check(workspace);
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
        assertThat(output)
                .contains("workspaceId=" + workspace + ", rotationAttempted=true, status=-")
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

    private GitLabGraphQlClientProvider graphQl(long workspace, String token, AtomicReference<String> body) {
        var http = WebClient.builder()
                .filter(filter.filter())
                .exchangeFunction(request -> Mono.just(ClientResponse.create(HttpStatus.OK)
                        .header("Content-Type", "application/json")
                        .body(body.get())
                        .build()))
                .build();
        var tokens = mock(GitLabTokenService.class);
        when(tokens.access(workspace)).thenReturn(new ServerAccess("https://gitlab.com", token));
        return new GitLabGraphQlClientProvider(
                HttpGraphQlClient.builder(http).build(),
                tokens,
                mock(GitLabRateLimitTracker.class),
                new ProviderGraphQlClientFactory(),
                filter);
    }

    private List<@Nullable String> audits(Connection connection, String eventType) {
        return jdbc.queryForList(
                "select detail from connection_audit where connection_id = ? and workspace_id = ? and event_type = ?",
                String.class,
                connection.getId(),
                connection.getWorkspaceId(),
                eventType);
    }

    private WebClient client(HttpStatus status) {
        return WebClient.builder()
                .filter(filter.filter())
                .exchangeFunction(
                        request -> Mono.just(ClientResponse.create(status).build()))
                .build();
    }

    /** The upgrade leaves such a pair as it is. Neither token is renewed, because that would end it for the other. */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldKeepTwoWorkspacesWithOneTokenRunningUntilOneHasItsOwn(CapturedOutput output) {
        var first = connectionFromBeforeTheUpgrade("pair");
        var second = connectionFromBeforeTheUpgrade("pair");
        when(rotation.probe(any()))
                .thenReturn(new GitLabTokenRotationClient.TokenInfo(
                        1, 93L, LocalDate.now(ZoneOffset.UTC).plusDays(2)));

        scheduler().rotateTokens();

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
        lifecycle.check(second.getWorkspaceId());
        assertThat(tokenOf(second)).isEqualTo("second-renewed");
        assertThat(output)
                .contains("GitLab token rotation held back, because the workspace is not known as the only holder")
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

            lifecycle.check(renewed.getWorkspaceId());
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

    private GitLabTokenRotationScheduler scheduler() {
        return new GitLabTokenRotationScheduler(queries, activeWorkspaces, webhooks, sharedTokens);
    }

    private Connection connection(String token) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("token-" + UUID.randomUUID()));
        var connection = new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.com", 42L, null));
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
