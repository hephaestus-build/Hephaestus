package de.tum.cit.aet.hephaestus.connections.integrations.github.installation;

import static de.tum.cit.aet.hephaestus.work.integrations.github.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventConsumer;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationHistory;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.client.GitHubAppCalls;
import de.tum.cit.aet.hephaestus.connections.integrations.github.client.GitHubAppCallsFixture;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.integrations.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.webhook.OutlineWebhookClient;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.webhook.OutlineWebhookClient.Subscription;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.webhook.OutlineWebhookUrl;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.github.lifecycle.GitHubClosedWorkspaceErasure;
import de.tum.cit.aet.hephaestus.work.integrations.github.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.work.sync.MutableClock;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.exception.WorkspaceLifecycleViolationException;
import de.tum.cit.aet.hephaestus.workspaces.spi.ClosedWorkspaceErasure;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * A GitHub App uninstall closes the workspace and keeps its other connections, such as Outline, at their providers. An
 * uninstall of an installation that the workspace does not use changes nothing. The installation events arrive through
 * the real handler; GitHub and Outline are fixtures.
 */
// The same context as OutlineDocumentSyncIntegrationTest: Outline is off by default, and a removal skips a
// connection whose integration is off.
@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
class GitHubUninstallProviderResourceCleanupIntegrationTest extends BaseIntegrationTest {
    private static final String OUTLINE = "https://outline.example.test";

    @Autowired
    private IdentityProviderRepository identityProviders;

    @Autowired
    private OrganizationService organizationService;

    @Autowired
    private GitHubInstallationBinding binding;

    @Autowired
    private GitHubInstallations gitHubInstallations;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private RecordedConnections recordedConnections;

    @Autowired
    private InstallationHistory history;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLocks locks;

    @Autowired
    private ConnectionWebhooks connectionWebhooks;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private GitHubConnectionStrategy gitHubStrategy;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private PublicApiUrls urls;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private ClosedWorkspaceErasure closedWorkspaces;

    @Autowired
    private PracticeModelTestFixtures modelFixtures;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Autowired
    private ProviderEventConsumer consumer;

    @Autowired
    private WebTestClient http;

    @Autowired
    private ApplicationContext context;

    @Value("${hephaestus.integration.github.webhook-secret}")
    private String webhookSecret;

    /** The shared test double of the base context. */
    @Autowired
    private OutlineWebhookClient outlineWebhookClient;

    private final GitHubAppTokenService appTokens = mock(GitHubAppTokenService.class);

    /** Outline's subscriptions, from id to URL. */
    private final ConcurrentHashMap<String, String> outline = new ConcurrentHashMap<>();

    private GitHubInstallationEventHandler installations;

    @BeforeEach
    void setUp() {
        // An attempt that an earlier test left open would hold a new installation back.
        jdbc.update("DELETE FROM oauth_state_nonce WHERE kind = 'GITHUB'");
        PublicAddressRows.belongTo(jdbc, urls);
        if (identityProviders
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .isEmpty()) {
            identityProviders.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com"));
        }
        installations = new GitHubInstallationEventHandler(binding, appTokens);
        when(outlineWebhookClient.listWebhookSubscriptions(anyString(), anyString()))
                .thenAnswer(call -> outline.entrySet().stream()
                        .map(subscription ->
                                new Subscription(subscription.getKey(), null, subscription.getValue(), null))
                        .toList());
        when(outlineWebhookClient.deleteWebhookSubscription(anyString(), anyString(), anyString()))
                .thenAnswer(call -> {
                    if (TransactionSynchronizationManager.isActualTransactionActive())
                        throw new IllegalStateException("A provider call ran inside a transaction");
                    return outline.remove(call.<String>getArgument(2)) != null;
                });
    }

    @AfterEach
    void forgetOutline() {
        reset(outlineWebhookClient);
    }

    @Test
    void shouldCloseTheWorkspaceAndKeepItsOutlineSubscriptionWhenGitHubReportsTheUninstall() throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        String subscription = "subscription-" + UUID.randomUUID();
        Connection outlineConnection = outlineConnection(workspace, subscription);

        handle(installations, installationEvent("installation.deleted", installationId));

        assertThat(workspaceStatus(workspace)).isEqualTo("SUSPENDED");
        assertThat(jdbc.queryForObject(
                        "SELECT closing_at IS NOT NULL FROM workspace WHERE id = ?", Boolean.class, workspace.getId()))
                .isTrue();
        assertThat(githubState(workspace)).isEqualTo("DISCONNECTED");
        assertThat(stateOf(outlineConnection)).isEqualTo("ACTIVE");
        assertThat(outline).containsKey(subscription);
    }

    /** The suspension was read before the uninstall, and it is applied after it. */
    @Test
    void shouldOnlyCloseTheWorkspaceWhenASuspensionIsAppliedAfterTheUninstall() throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        handle(installations, installationEvent("installation.deleted", installationId));

        binding.reportSuspension(installationId, true);

        assertThat(jdbc.queryForObject(
                        "SELECT closing_at IS NOT NULL AND suspended_by_admin_at IS NULL FROM workspace WHERE id = ?",
                        Boolean.class,
                        workspace.getId()))
                .isTrue();
    }

    @Test
    void shouldReopenAnActiveWorkspaceWhenASuspendedInstallationIsReplacedAfterItsUninstall() throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        long accountId = accountId(workspace);
        binding.reportSuspension(installationId, true);
        handle(installations, installationEvent("installation.deleted", installationId));

        handle(installations, installationEvent("installation.created", newInstallationId(), accountId));

        assertThat(workspaceStatus(workspace)).isEqualTo("ACTIVE");
    }

    /** The new installation reads the workspace, and then waits for the uninstall of the one before it. */
    @Test
    void shouldReopenTheWorkspaceWhenTheNewInstallationWaitsForTheUninstall() throws Exception {
        long installationId = newInstallationId();
        long replacementId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        var uninstall = HeldTransaction.holdIn(transactionTemplate, jdbc, () -> binding.end(installationId));

        var install = CompletableFuture.runAsync(() -> reinstall(replacementId, installationId));
        uninstall.commitAfter(install, () -> assertThat(install).isNotDone());
        install.get(20, TimeUnit.SECONDS);

        assertThat(workspaceStatus(workspace)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject(
                        "SELECT closing_at IS NULL FROM workspace WHERE id = ?", Boolean.class, workspace.getId()))
                .isTrue();
        assertThat(installationState(workspace, replacementId)).isEqualTo("ACTIVE");
    }

    @Test
    void shouldNotConnectTheWorkspaceWhenTheNewInstallationWaitsForAnOwnersDeletion() throws Exception {
        long installationId = newInstallationId();
        long replacementId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        var deletion = HeldTransaction.holdIn(
                transactionTemplate,
                jdbc,
                () -> jdbc.update(
                        "UPDATE workspace SET deletion_requested_at = now() WHERE id = ?", workspace.getId()));

        var install = CompletableFuture.runAsync(() -> reinstall(replacementId, installationId));
        deletion.commitAfter(install, () -> assertThat(install).isNotDone());
        install.get(20, TimeUnit.SECONDS);

        assertThat(recordedConnections.findInstallationWorkspaceId(replacementId))
                .isEmpty();
        assertThat(installationState(workspace, installationId)).isEqualTo("ACTIVE");
    }

    @Test
    void shouldLetAWriteOfTheConnectionFinishAndRefuseTheNextOneWhenGitHubReportsTheUninstall() throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        ConnectionFencingToken fencingToken = connections
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow()
                .fencingToken();
        var writer = HeldTransaction.holdIn(
                transactionTemplate,
                jdbc,
                () -> assertThat(locks.share(workspace.getId(), fencingToken)).isTrue());

        var uninstall = CompletableFuture.runAsync(() -> binding.end(installationId));
        writer.commitAfter(uninstall, () -> assertThat(uninstall).isNotDone());
        uninstall.get(20, TimeUnit.SECONDS);

        assertThat(githubState(workspace)).isEqualTo("DISCONNECTED");
        assertThat(workspaceStatus(workspace)).isEqualTo("SUSPENDED");
        boolean next = Boolean.TRUE.equals(
                transactionTemplate.execute(status -> locks.share(workspace.getId(), fencingToken)));
        assertThat(next).isFalse();
    }

    /** The purge ends the connection, which also ends GitHub's pause. The history names the status before the purge. */
    @Test
    void shouldRecordThatTheWorkspaceWasSuspendedWhenItIsPurgedDuringGitHubsPause() throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        binding.reportSuspension(installationId, true);

        lifecycle.purgeWorkspace(context(workspace), owner(workspace));

        assertThat(jdbc.queryForList(
                        "SELECT old_value::text FROM config_audit_event"
                                + " WHERE workspace_id = ? AND entity_type = 'WORKSPACE_STATUS' ORDER BY id DESC LIMIT 1",
                        String.class,
                        workspace.getId()))
                .singleElement()
                .asString()
                .contains("SUSPENDED");
    }

    /**
     * The end of the GitHub connection ends GitHub's pause. The status is read while Outline removes the subscription,
     * so it is what a server that stops there leaves in the database.
     */
    @Test
    void shouldStaySuspendedDuringTheRemovalAtTheProvidersWhenItIsPurgedDuringGitHubsPause() throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        binding.reportSuspension(installationId, true);
        // Stored after GitHub's connection, so its removal comes after the end of that connection.
        outlineConnection(workspace, "subscription-" + UUID.randomUUID());
        var during = new ConcurrentLinkedQueue<String>();
        when(outlineWebhookClient.deleteWebhookSubscription(anyString(), anyString(), anyString()))
                .thenAnswer(call -> {
                    during.add("GitHub " + githubState(workspace) + ", workspace " + workspaceStatus(workspace));
                    return outline.remove(call.<String>getArgument(2)) != null;
                });

        lifecycle.purgeWorkspace(context(workspace), owner(workspace));

        assertThat(during).isNotEmpty().noneMatch(state -> state.endsWith("workspace ACTIVE"));
        assertThat(workspaceStatus(workspace)).isEqualTo("PURGED");
    }

    @Test
    void shouldEndGitHubsPauseWhenADisconnectWaitsForASuspension() throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        var suspension =
                HeldTransaction.holdIn(transactionTemplate, jdbc, () -> binding.reportSuspension(installationId, true));

        var disconnect = CompletableFuture.runAsync(() -> disconnectGitHub(workspace, installationId));
        suspension.commitAfter(disconnect, () -> assertThat(disconnect).isNotDone());
        disconnect.get(20, TimeUnit.SECONDS);

        assertThat(githubState(workspace)).isEqualTo("DISCONNECTED");
        assertThat(workspaceStatus(workspace)).isEqualTo("ACTIVE");
    }

    @Test
    void shouldNotPauseTheWorkspaceWhenASuspensionWaitsForADisconnect() throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        var disconnect = HeldTransaction.holdIn(
                transactionTemplate,
                jdbc,
                () -> connectionLifecycle.disconnect(
                        gitHubConnection(workspace, installationId), byAdmin(), gitHubStrategy));

        var suspension = CompletableFuture.runAsync(() -> binding.reportSuspension(installationId, true));
        disconnect.commitAfter(suspension, () -> assertThat(suspension).isNotDone());
        suspension.get(20, TimeUnit.SECONDS);

        assertThat(githubState(workspace)).isEqualTo("DISCONNECTED");
        assertThat(workspaceStatus(workspace)).isEqualTo("ACTIVE");
    }

    @Test
    void shouldEraseTheClosedWorkspaceAndRemoveItsOutlineSubscriptionWhenTheOwnerDeletesIt() throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        String subscription = "subscription-" + UUID.randomUUID();
        Connection outlineConnection = outlineConnection(workspace, subscription);
        handle(installations, installationEvent("installation.deleted", installationId));

        lifecycle.purgeWorkspace(context(workspace), owner(workspace));

        assertThat(workspaceStatus(workspace)).isEqualTo("PURGED");
        assertThat(jdbc.queryForObject(
                        "SELECT w.closing_at IS NULL AND NOT EXISTS"
                                + " (SELECT 1 FROM github.workspace_organization o WHERE o.workspace_id = w.id)"
                                + " FROM workspace w WHERE w.id = ?",
                        Boolean.class,
                        workspace.getId()))
                .as("the purge ends the closing and unlinks the mirror")
                .isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT credentials_encrypted IS NULL FROM connection WHERE workspace_id = ? AND id = ?",
                        Boolean.class,
                        workspace.getId(),
                        outlineConnection.getId()))
                .isTrue();
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(outline).doesNotContainKey(subscription));
    }

    @Test
    void shouldKeepTheWorkspaceWhenAnAdminDisconnectedGitHubBeforeTheUninstallIsReported() throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        Connection outlineConnection = outlineConnection(workspace, "subscription-" + UUID.randomUUID());
        disconnectGitHub(workspace, installationId);

        var deleted = installationEvent("installation.deleted", installationId);
        handle(installations, deleted);
        handle(installations, deleted);

        assertThat(workspaceStatus(workspace)).isEqualTo("ACTIVE");
        assertThat(stateOf(outlineConnection)).isEqualTo("ACTIVE");
        assertThat(githubState(workspace)).isEqualTo("DISCONNECTED");
    }

    @Test
    void shouldKeepTheWorkspaceWhenAnInstallationThatWasReplacedIsUninstalled() throws Exception {
        long replacedId = newInstallationId();
        long currentId = newInstallationId();
        Workspace workspace = installedWorkspace(replacedId);
        Connection outlineConnection = outlineConnection(workspace, "subscription-" + UUID.randomUUID());
        reinstall(currentId, accountId(workspace));
        assertThat(installationState(workspace, replacedId)).isEqualTo("DISCONNECTED");

        handle(installations, installationEvent("installation.deleted", replacedId));

        assertThat(workspaceStatus(workspace)).isEqualTo("ACTIVE");
        assertThat(stateOf(outlineConnection)).isEqualTo("ACTIVE");
        assertThat(installationState(workspace, currentId)).isEqualTo("ACTIVE");
    }

    @Test
    void shouldKeepTheWorkspaceWhenItReadsItsWorkFromGitLabNow() throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        transactionTemplate.executeWithoutResult(status -> {
            Connection github = connections
                    .findByProviderAccount(workspace.getId(), IntegrationKind.GITHUB, Long.toString(installationId))
                    .orElseThrow();
            ConnectionFixtures.reachState(github, ConnectionState.DISCONNECTED);
            connections.saveAndFlush(github);
        });
        long organizationId = Objects.requireNonNull(WorkspaceTestFixtures.organizationOf(workspace));
        Connection gitlab = gitLabConnection(workspace);

        handle(installations, installationEvent("installation.deleted", installationId));

        assertThat(workspaceStatus(workspace)).isEqualTo("ACTIVE");
        assertThat(stateOf(gitlab)).isEqualTo("ACTIVE");
        assertThat(githubState(workspace)).isEqualTo("DISCONNECTED");
        assertThat(WorkspaceTestFixtures.organizationOf(workspace))
                .as("the erasure of the mirror would unlink the organization")
                .isEqualTo(organizationId);

        ConnectionFixtures.end(connectionLifecycle, gitlab);
        handle(installations, installationEvent("installation.deleted", installationId));

        assertThat(workspaceStatus(workspace)).isEqualTo("ACTIVE");
    }

    @Test
    void shouldNotCloseAgainForAnEarlierUninstallAfterAnotherInstallationWasUsedAndDisconnected() throws Exception {
        long originalId = newInstallationId();
        Workspace workspace = installedWorkspace(originalId);
        var deleted = installationEvent("installation.deleted", originalId);
        handle(installations, deleted);
        long replacementId = newInstallationId();
        when(appTokens.isInstallationSuspended(replacementId)).thenReturn(false);
        handle(installations, installationEvent("installation.created", replacementId, originalId));
        assertThat(recordedConnections
                        .findInstallationWorkspaceId(replacementId)
                        .flatMap(workspaceRepository::findById))
                .hasValueSatisfying(reopened -> assertThat(reopened.getId()).isEqualTo(workspace.getId()));
        assertThat(workspaceStatus(workspace)).isEqualTo("ACTIVE");
        disconnectGitHub(workspace, replacementId);

        handle(installations, deleted);

        assertThat(workspaceStatus(workspace)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject(
                        "SELECT closing_at IS NULL FROM workspace WHERE id = ?", Boolean.class, workspace.getId()))
                .isTrue();
    }

    @Test
    void shouldEraseTheClosedWorkspaceAtItsErasureDateWhenGitHubConfirmsTheAppIsGone() throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        String subscription = "subscription-" + UUID.randomUUID();
        outlineConnection(workspace, subscription);
        handle(installations, installationEvent("installation.deleted", installationId));
        Instant eraseAfter = scheduleErasure(workspace);
        appIsGone(workspace, installationId);

        erasure().eraseDue(eraseAfter.minusSeconds(60));
        assertThat(workspaceStatus(workspace)).as("before its date").isEqualTo("SUSPENDED");

        erasure().eraseDue(eraseAfter.plusSeconds(1));

        assertThat(workspaceStatus(workspace)).isEqualTo("PURGED");
        assertThat(eraseAfter(workspace)).isNull();
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(outline).doesNotContainKey(subscription));
    }

    @Test
    void shouldLeaveAQueuedReviewOfAClosedWorkspaceAloneWhenTheErasureIsNotDue() throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        var review = modelFixtures
                .work(workspace, "waiting-work-" + workspace.getId(), "slack.thread", 1L)
                .review();
        handle(installations, installationEvent("installation.deleted", installationId));
        Instant eraseAfter = scheduleErasure(workspace);

        assertThat(closedWorkspaces.eraseIfDue(workspace.getId(), eraseAfter.minusSeconds(1)))
                .isFalse();

        assertThat(jdbc.queryForObject(
                        "SELECT cancel_requested FROM review WHERE id = ?", Boolean.class, review.getId()))
                .isFalse();
    }

    /** An uninstall names an installation and no workspace, so a pause of the workspace holds nothing back. */
    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldCloseAPausedWorkspaceLikeAnActiveOneWhenTheSignedUninstallArrives(boolean pausedByGitHub)
            throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        monitors.saveAndFlush(connectedRepository(workspace, workspace.getAccountLogin() + "/app", installationId));
        long monitored = monitoredRepositories(workspace);
        Connection otherTool = outlineConnection(workspace, "subscription-" + UUID.randomUUID());
        if (pausedByGitHub) {
            when(appTokens.isInstallationSuspended(installationId)).thenReturn(true);
            handle(installations, installationEvent("installation.suspend", installationId));
        } else {
            lifecycle.suspendWorkspace(workspace.getWorkspaceSlug());
        }
        assertThat(workspaceStatus(workspace)).isEqualTo(pausedByGitHub ? "ACTIVE" : "SUSPENDED");
        assertThat(isClosed(workspace)).isFalse();
        // Every installation event has one order, so an event of an earlier test could hold this one back.
        jdbc.update("DELETE FROM provider_event");

        String delivery = UUID.randomUUID().toString();
        postSigned(delivery, installationPayload("installation.deleted", installationId, installationId));
        handleUntilDone("github-" + delivery);

        assertThat(githubState(workspace)).isEqualTo("DISCONNECTED");
        assertThat(isClosed(workspace)).isTrue();
        assertThat(monitoredRepositories(workspace))
                .as("a closed workspace keeps its data")
                .isEqualTo(monitored);
        assertThat(stateOf(otherTool)).isEqualTo("ACTIVE");
        assertThat(eraseAfter(workspace)).as("only an owner sets the date").isNull();
        Instant eraseAfter = scheduleErasure(workspace);
        assertThat(eraseAfter).isCloseTo(Instant.now().plus(Workspace.ERASURE_GRACE), within(Duration.ofMinutes(5)));
        appIsGone(workspace, installationId);
        erasure().eraseDue(eraseAfter.minusSeconds(60));
        assertThat(monitoredRepositories(workspace)).as("before its date").isEqualTo(monitored);

        erasure().eraseDue(eraseAfter.plusSeconds(1));

        assertThat(workspaceStatus(workspace)).isEqualTo("PURGED");
        assertThat(monitoredRepositories(workspace)).isZero();
    }

    @Test
    void shouldAskOnlyTheAppThatOwnedTheInstallationBeforeErasing() throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        handle(installations, installationEvent("installation.deleted", installationId));
        Instant due = scheduleErasure(workspace).plusSeconds(1);
        appIsGone(workspace, installationId);

        when(appTokens.appId()).thenReturn(2L);
        erasure().eraseDue(due);

        assertThat(workspaceStatus(workspace)).isEqualTo("SUSPENDED");
        assertThat(eraseAfter(workspace)).isNotNull();
        verify(appTokens, never()).installation(installationId);

        when(appTokens.appId()).thenReturn(1L);
        erasure().eraseDue(due.plus(Duration.ofDays(1)));
        assertThat(workspaceStatus(workspace)).isEqualTo("PURGED");
    }

    @Test
    void shouldKeepTheWorkspaceWhenTheRecordedAppIsUnknown() throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        handle(installations, installationEvent("installation.deleted", installationId));
        Instant due = scheduleErasure(workspace).plusSeconds(1);
        appIsGone(workspace, installationId);
        jdbc.update("UPDATE connection SET github_app_id = NULL WHERE workspace_id = ?", workspace.getId());

        erasure().eraseDue(due);

        assertThat(workspaceStatus(workspace)).isEqualTo("SUSPENDED");
        verify(appTokens, never()).installation(installationId);
    }

    @ParameterizedTest
    @CsvSource({
        "installation, 200",
        "installation, 401",
        "installation, 403",
        "installation, 429",
        "installation, 502",
        "account, 401",
        "account, 403",
        "account, 429",
        "account, 502"
    })
    void shouldKeepTheWorkspaceUntilGitHubConfirmsAbsenceOnTheNextRun(String lookup, int status) throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        handle(installations, installationEvent("installation.deleted", installationId));
        Instant due = scheduleErasure(workspace).plusSeconds(1);
        long accountId = accountId(workspace);
        var clock = MutableClock.atFixedInstant();
        Instant retry = clock.instant().plus(Duration.ofDays(1));
        var calls = GitHubAppCallsFixture.over(
                (request, _) -> {
                    String path = request.url().getPath();
                    boolean account = path.equals("/user/" + accountId);
                    if (account && lookup.equals("installation")) {
                        return Mono.just(ClientResponse.create(HttpStatus.OK)
                                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                                .body("{\"id\":" + accountId + ",\"login\":\"renamed\",\"type\":\"Organization\"}")
                                .build());
                    }
                    if ((account || path.equals("/orgs/renamed/installation"))
                            && clock.instant().isBefore(retry)) {
                        var response = ClientResponse.create(HttpStatus.valueOf(status));
                        if (status == 429) response.header(HttpHeaders.RETRY_AFTER, "60");
                        if (status == 200)
                            response.header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                                    .body("{\"id\":505,\"account\":{\"id\":" + accountId + "}}");
                        return Mono.just(response.build());
                    }
                    return Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());
                },
                clock);
        var job = erasure(workspace, calls);

        job.eraseDue(due);
        assertThat(workspaceStatus(workspace)).isEqualTo("SUSPENDED");
        assertThat(eraseAfter(workspace)).isNotNull();

        clock.advance(Duration.ofDays(1));
        job.eraseDue(due.plus(Duration.ofDays(1)));
        assertThat(workspaceStatus(workspace)).isEqualTo("PURGED");
    }

    @Test
    void shouldKeepTheWorkspaceWhenTheAccountIsRenamedDuringTheLookup() throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        handle(installations, installationEvent("installation.deleted", installationId));
        Instant due = scheduleErasure(workspace).plusSeconds(1);
        long accountId = accountId(workspace);
        var renamed = new AtomicBoolean();
        var calls = GitHubAppCallsFixture.over((request, _) -> {
            String path = request.url().getPath();
            if (path.equals("/user/" + accountId)) {
                String login = renamed.get() ? "current" : "former";
                return Mono.just(ClientResponse.create(HttpStatus.OK)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                        .body("{\"id\":" + accountId + ",\"login\":\"" + login + "\",\"type\":\"Organization\"}")
                        .build());
            }
            if (path.equals("/orgs/former/installation")) renamed.set(true);
            return Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());
        });

        erasure(workspace, calls).eraseDue(due);

        assertThat(renamed).isTrue();
        assertThat(workspaceStatus(workspace)).isEqualTo("SUSPENDED");
        assertThat(eraseAfter(workspace)).isNotNull();
    }

    @Test
    void shouldKeepTheClosedWorkspaceWhenGitHubDoesNotConfirmTheAppIsGone() throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        handle(installations, installationEvent("installation.deleted", installationId));
        Instant eraseAfter = scheduleErasure(workspace);
        appIsGone(workspace, installationId);
        long accountId = accountId(workspace);

        Instant due = eraseAfter.plusSeconds(1);

        // The organization changed its login: the job asks by account id.
        jdbc.update("UPDATE workspace SET account_login = ? WHERE id = ?", "renamed-org", workspace.getId());
        doReturn(true).when(appTokens).installedOnAccount(accountId);
        erasure().eraseDue(due);
        assertThat(workspaceStatus(workspace))
                .as("the organization has the app again")
                .isEqualTo("SUSPENDED");

        doThrow(new IllegalStateException("GitHub gave no answer"))
                .when(appTokens)
                .installedOnAccount(accountId);
        erasure().eraseDue(due);
        assertThat(workspaceStatus(workspace)).as("GitHub gave no answer").isEqualTo("SUSPENDED");

        doReturn(false).when(appTokens).installedOnAccount(accountId);
        doReturn(installation(installationId)).when(appTokens).installation(installationId);
        erasure().eraseDue(due);
        assertThat(workspaceStatus(workspace))
                .as("the installation still exists")
                .isEqualTo("SUSPENDED");
        assertThat(eraseAfter(workspace)).isNotNull();
    }

    /** The new installation can wait for a person, or its event can be lost, so only GitHub knows of it. */
    @Test
    void shouldEraseTheClosedWorkspaceOfAPersonalAccountOnlyWhenTheAccountHasNoInstallation() throws Exception {
        long installationId = newInstallationId();
        when(appTokens.isInstallationSuspended(installationId)).thenReturn(false);
        var created = installationPayload("installation.created", installationId, installationId);
        ((ObjectNode) created.get("installation")).put("target_type", "User");
        ((ObjectNode) created.get("installation").get("account")).put("type", "User");
        handle(installations, objectMapper.treeToValue(created, GitHubInstallationEventDTO.class));
        Workspace workspace = recordedConnections
                .findInstallationWorkspaceId(installationId)
                .flatMap(workspaceRepository::findById)
                .orElseThrow();
        assertThat(WorkspaceTestFixtures.organizationOf(workspace)).isNull();
        binding.end(installationId);
        Instant due = scheduleErasure(workspace).plusSeconds(1);
        when(appTokens.isAppConfigured()).thenReturn(true);
        when(appTokens.appId()).thenReturn(1L);
        when(appTokens.installation(installationId)).thenThrow(new InstallationNotFoundException(installationId));

        when(appTokens.installedOnAccount(installationId)).thenReturn(true);
        erasure().eraseDue(due);
        assertThat(workspaceStatus(workspace))
                .as("the person has the app again")
                .isEqualTo("SUSPENDED");

        when(appTokens.installedOnAccount(installationId)).thenReturn(false);
        erasure().eraseDue(due);
        assertThat(workspaceStatus(workspace)).isEqualTo("PURGED");
    }

    @Test
    void shouldKeepTheClosedWorkspaceWhenTheOwnerCancelsTheErasure() throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        handle(installations, installationEvent("installation.deleted", installationId));
        Instant eraseAfter = scheduleErasure(workspace);
        appIsGone(workspace, installationId);

        lifecycle.cancelErasure(context(workspace));
        erasure().eraseDue(eraseAfter.plusSeconds(1));

        assertThat(workspaceStatus(workspace)).isEqualTo("SUSPENDED");
        assertThat(eraseAfter(workspace)).isNull();
        assertThat(scheduleErasure(workspace))
                .as("a new confirmation sets a new date")
                .isAfter(eraseAfter);
    }

    @Test
    void shouldClearTheErasureDateWhenTheOrganizationInstallsTheAppAgain() throws Exception {
        long originalId = newInstallationId();
        Workspace workspace = installedWorkspace(originalId);
        handle(installations, installationEvent("installation.deleted", originalId));
        Instant eraseAfter = scheduleErasure(workspace);
        long replacementId = newInstallationId();
        when(appTokens.isInstallationSuspended(replacementId)).thenReturn(false);

        handle(installations, installationEvent("installation.created", replacementId, originalId));
        appIsGone(workspace, originalId);
        erasure().eraseDue(eraseAfter.plusSeconds(1));

        assertThat(workspaceStatus(workspace)).isEqualTo("ACTIVE");
        assertThat(eraseAfter(workspace)).isNull();
    }

    @Test
    void shouldRefuseAnErasureDateForAWorkspaceThatIsNotClosed() throws Exception {
        Workspace workspace = installedWorkspace(newInstallationId());

        assertThatThrownBy(() -> lifecycle.scheduleErasure(context(workspace)))
                .isInstanceOf(WorkspaceLifecycleViolationException.class);
        assertThat(eraseAfter(workspace)).isNull();
    }

    /** Sends an installation event as GitHub does. */
    private void postSigned(String delivery, ObjectNode payload) throws GeneralSecurityException {
        byte[] body = objectMapper.writeValueAsBytes(payload);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(webhookSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        http.post()
                .uri(ApiWebTestClient.root(context, "/webhooks/github"))
                .header("X-GitHub-Event", "installation")
                .header("X-GitHub-Delivery", delivery)
                .header("X-Hub-Signature-256", "sha256=" + HexFormat.of().formatHex(mac.doFinal(body)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isAccepted()
                .expectBody(Void.class);
    }

    /** Handles the stored event. */
    private void handleUntilDone(String deliveryKey) {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            consumer.claimAndHandle();
            assertThat(jdbc.queryForObject(
                            "SELECT state FROM provider_event WHERE delivery_key = ?", String.class, deliveryKey))
                    .isEqualTo("DONE");
        });
    }

    private @Nullable Boolean isClosed(Workspace workspace) {
        return jdbc.queryForObject(
                "SELECT closing_at IS NOT NULL FROM workspace WHERE id = ?", Boolean.class, workspace.getId());
    }

    private long monitoredRepositories(Workspace workspace) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM github.connected_repository WHERE workspace_id = ?",
                Long.class,
                workspace.getId()));
    }

    private GitHubClosedWorkspaceErasure erasure(Workspace workspace, GitHubAppCalls calls) {
        var tokens = new GitHubAppTokenService(calls, mock(ConnectionProblemRecorder.class));
        jdbc.update(
                "UPDATE connection SET github_app_id = ? WHERE workspace_id = ?", tokens.appId(), workspace.getId());
        var asked = new GitHubAppInstallations(tokens, calls, gitHubInstallations);
        return new GitHubClosedWorkspaceErasure(closedWorkspaces, history, tokens, asked, organizationService);
    }

    private GitHubClosedWorkspaceErasure erasure() {
        var asked = new GitHubAppInstallations(
                appTokens, GitHubAppCallsFixture.over((request, next) -> next.exchange(request)), gitHubInstallations);
        return new GitHubClosedWorkspaceErasure(closedWorkspaces, history, appTokens, asked, organizationService);
    }

    /** GitHub answers that the installation is deleted, and that the account has no installation. */
    private void appIsGone(Workspace workspace, long installationId) {
        when(appTokens.isAppConfigured()).thenReturn(true);
        when(appTokens.appId()).thenReturn(1L);
        when(appTokens.installation(installationId)).thenThrow(new InstallationNotFoundException(installationId));
        when(appTokens.installedOnAccount(accountId(workspace))).thenReturn(false);
    }

    /** The GitHub id of the account that a new installation reopens the workspace for. */
    private long accountId(Workspace workspace) {
        Long organizationId = Objects.requireNonNull(WorkspaceTestFixtures.organizationOf(
                workspaceRepository.findById(workspace.getId()).orElseThrow()));
        return organizationService.findNativeId(organizationId).orElseThrow();
    }

    private Instant scheduleErasure(Workspace workspace) {
        return Objects.requireNonNull(
                lifecycle.scheduleErasure(context(workspace)).getEraseAfter());
    }

    /** A new person who owns the workspace. */
    private long owner(Workspace workspace) {
        long owner = Objects.requireNonNull(accounts.save(new Account("Owner")).getId());
        memberships.createMembership(workspace, owner, Membership.WorkspaceRole.OWNER);
        return owner;
    }

    private WorkspaceContext context(Workspace workspace) {
        return WorkspaceContext.fromWorkspace(
                workspaceRepository.findById(workspace.getId()).orElseThrow(), Set.of(), null);
    }

    private @Nullable Instant eraseAfter(Workspace workspace) {
        OffsetDateTime eraseAfter = jdbc.queryForObject(
                "SELECT erase_after FROM workspace WHERE id = ?", OffsetDateTime.class, workspace.getId());
        return eraseAfter == null ? null : eraseAfter.toInstant();
    }

    private static GitHubAppTokenService.AppInstallation installation(long id) {
        return new GitHubAppTokenService.AppInstallation(id, "Organization", null, null, null);
    }

    private static long newInstallationId() {
        return Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 1_000_000_000L) + 1;
    }

    /** GitHub reports a new installation on the organization of {@link #installedWorkspace}. */
    private void reinstall(long installationId, long accountId) {
        binding.report(new InstallationData(
                installationId,
                accountId,
                "uninstall-" + accountId,
                GitHubAccountType.ORGANIZATION,
                null,
                List.of(),
                null));
    }

    private Workspace installedWorkspace(long installationId) throws Exception {
        when(appTokens.isInstallationSuspended(installationId)).thenReturn(false);
        handle(installations, installationEvent("installation.created", installationId));
        return recordedConnections
                .findInstallationWorkspaceId(installationId)
                .flatMap(workspaceRepository::findById)
                .orElseThrow();
    }

    /** As an admin's request does it: the connection ends and the mirror is erased. */
    private void disconnectGitHub(Workspace workspace, long installationId) {
        ConnectionFixtures.disconnect(
                connectionLifecycle, erasures, gitHubConnection(workspace, installationId), byAdmin(), gitHubStrategy);
    }

    private Connection gitHubConnection(Workspace workspace, long installationId) {
        return connections
                .findByProviderAccount(workspace.getId(), IntegrationKind.GITHUB, Long.toString(installationId))
                .orElseThrow();
    }

    private static ConnectionLifecycle.Cause byAdmin() {
        return ConnectionLifecycle.Cause.byAccount(
                "DISCONNECT", "ADMIN", null, "disconnect-" + UUID.randomUUID(), null);
    }

    private Connection gitLabConnection(Workspace workspace) {
        return Objects.requireNonNull(transactionTemplate.execute(status -> {
            var config = new GitLabConfig("https://gitlab.example.test", 31L, null);
            Connection connection = new Connection(workspace.getId(), IntegrationKind.GITLAB, config);
            ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
            return connections.saveAndFlush(connection);
        }));
    }

    private @Nullable String workspaceStatus(Workspace workspace) {
        return jdbc.queryForObject("SELECT status FROM workspace WHERE id = ?", String.class, workspace.getId());
    }

    private @Nullable String stateOf(Connection connection) {
        return jdbc.queryForObject(
                "SELECT state FROM connection WHERE workspace_id = ? AND id = ?",
                String.class,
                connection.getWorkspaceId(),
                connection.getId());
    }

    private @Nullable String installationState(Workspace workspace, long installationId) {
        return jdbc.queryForObject(
                "SELECT state FROM connection WHERE workspace_id = ? AND github_installation_id = ?",
                String.class,
                workspace.getId(),
                installationId);
    }

    private @Nullable String githubState(Workspace workspace) {
        return jdbc.queryForObject(
                "SELECT state FROM connection WHERE workspace_id = ? AND kind = 'GITHUB'",
                String.class,
                workspace.getId());
    }

    private Connection outlineConnection(Workspace workspace, String subscription) {
        String key = "key-" + UUID.randomUUID().toString().substring(0, 8);
        String route = "route-" + UUID.randomUUID().toString().substring(0, 8);
        outline.put(subscription, OutlineWebhookUrl.of(urls, key + "/" + route).value());
        var config = new OutlineConfig(OUTLINE, "outline-team");

        return Objects.requireNonNull(transactionTemplate.execute(status -> {
            Connection connection = new Connection(workspace.getId(), IntegrationKind.OUTLINE, config);
            connection.setCredentials(new BearerToken("outline-token", null), converter);
            ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
            Connection saved = connections.saveAndFlush(connection);
            connectionWebhooks.replace(
                    saved, WebhookSet.NONE, ConnectionWebhookFixtures.subscription(subscription, key + "/" + route));
            return connections.saveAndFlush(saved);
        }));
    }

    private GitHubInstallationEventDTO installationEvent(String name, long installationId) throws Exception {
        return installationEvent(name, installationId, installationId);
    }

    private GitHubInstallationEventDTO installationEvent(String name, long installationId, long accountId)
            throws Exception {
        return objectMapper.treeToValue(
                installationPayload(name, installationId, accountId), GitHubInstallationEventDTO.class);
    }

    private ObjectNode installationPayload(String name, long installationId, long accountId) throws Exception {
        var event = (ObjectNode) objectMapper.readTree(
                new ClassPathResource("github/" + name + ".json").getContentAsString(StandardCharsets.UTF_8));
        var installation = (ObjectNode) event.get("installation");
        installation.put("id", installationId);
        // Its own account, so no workspace of an earlier test claims the installation.
        ((ObjectNode) installation.get("account")).put("id", accountId).put("login", "uninstall-" + accountId);
        return event;
    }
}
