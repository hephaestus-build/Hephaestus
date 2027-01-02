package de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookClient;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookClient.Subscription;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookUrl;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventConsumer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.exception.WorkspaceLifecycleViolationException;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * A GitHub App uninstall closes the workspace and keeps its other connections, such as Outline, at their providers. An
 * uninstall of an installation that the workspace does not use changes nothing. The installation events arrive through
 * the real handler; GitHub and Outline are fixtures.
 */
// Outline is off by default, and a removal skips a connection whose integration is off.
@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
class GitHubUninstallProviderResourceCleanupIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String OUTLINE = "https://outline.example.test";

    private GitHubInstallationBinding binding;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLocks locks;

    private ConnectionWebhooks connectionWebhooks;

    private ConnectionLifecycle connectionLifecycle;

    /** Each call of this test binds the workspace that it names. */
    @Autowired
    void callers(
            FixtureSql fixtures,
            GitHubInstallationBinding binding,
            ConnectionWebhooks connectionWebhooks,
            ConnectionLifecycle connectionLifecycle,
            WorkspaceLifecycleService lifecycle) {
        this.binding = fixtures.asWorkspaceCaller(binding);
        this.connectionWebhooks = fixtures.asWorkspaceCaller(connectionWebhooks);
        this.connectionLifecycle = fixtures.asWorkspaceCaller(connectionLifecycle);
        this.lifecycle = fixtures.asWorkspaceCaller(lifecycle);
    }

    @Autowired
    private ConnectionErasures erasures;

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

    /** GitHub's answers about the App, also for the handlers of the inbox. */
    @MockitoBean
    private GitHubAppTokenService appTokens;

    /** Outline's subscriptions, from id to URL. */
    private final ConcurrentHashMap<String, String> outline = new ConcurrentHashMap<>();

    @Autowired
    private GitHubInstallationEventHandler installations;

    @Autowired
    private ActiveConnections sources;

    @BeforeEach
    void setUp() {
        // The App of the fixtures. A connection stores it, and the database refuses the 0 of a mock.
        when(appTokens.appId()).thenReturn(1L);
        // An attempt that an earlier test left open would hold a new installation back.
        jdbc.update("DELETE FROM oauth_state_nonce WHERE kind = 'GITHUB'");
        PublicAddressRows.belongTo(jdbc, urls);
        ensureGitHubProvider();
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

        handleOn(
                connectedWorkspace,
                connectedId,
                installations,
                installationEvent("installation.deleted", installationId));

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
        handleOn(
                connectedWorkspace,
                connectedId,
                installations,
                installationEvent("installation.deleted", installationId));

        binding.reportSuspension(connectedWorkspace, connectedId, installationId, true);

        assertThat(jdbc.queryForObject(
                        "SELECT closing_at IS NOT NULL AND suspended_by_admin_at IS NULL FROM workspace WHERE id = ?",
                        Boolean.class,
                        workspace.getId()))
                .isTrue();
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
                fixtureSql.transactionsOf(workspace.getId()),
                jdbc,
                () -> assertThat(locks.share(workspace.getId(), fencingToken)).isTrue());

        var uninstall = CompletableFuture.runAsync(
                inFirstOrganization(() -> binding.end(connectedWorkspace, connectedId, installationId)));
        writer.commitAfter(uninstall, () -> assertThat(uninstall).isNotDone());
        uninstall.get(20, TimeUnit.SECONDS);

        assertThat(githubState(workspace)).isEqualTo("DISCONNECTED");
        assertThat(workspaceStatus(workspace)).isEqualTo("SUSPENDED");
        boolean next = Boolean.TRUE.equals(fixtureSql
                .transactionsOf(workspace.getId())
                .execute(status -> locks.share(workspace.getId(), fencingToken)));
        assertThat(next).isFalse();
    }

    /** The purge ends the connection, which also ends GitHub's pause. The history names the status before the purge. */
    @Test
    void shouldRecordThatTheWorkspaceWasSuspendedWhenItIsPurgedDuringGitHubsPause() throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        binding.reportSuspension(connectedWorkspace, connectedId, installationId, true);

        lifecycle.purgeWorkspace(context(workspace), owner(workspace));

        var changes = WorkspaceTestFixtures.readInWorkspace(
                jdbc,
                workspace.getId(),
                bound -> bound.queryForList(
                        "SELECT old_value::text FROM config_audit_event"
                                + " WHERE workspace_id = ? AND entity_type = 'WORKSPACE_STATUS' ORDER BY id DESC LIMIT 1",
                        String.class,
                        workspace.getId()));
        assertThat(changes).singleElement().asString().contains("SUSPENDED");
    }

    /**
     * The end of the GitHub connection ends GitHub's pause. The status is read while Outline removes the subscription,
     * so it is what a server that stops there leaves in the database.
     */
    @Test
    void shouldStaySuspendedDuringTheRemovalAtTheProvidersWhenItIsPurgedDuringGitHubsPause() throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        binding.reportSuspension(connectedWorkspace, connectedId, installationId, true);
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
        var suspension = HeldTransaction.holdIn(
                fixtureSql.transactionsOf(connectedWorkspace),
                jdbc,
                () -> binding.reportSuspension(connectedWorkspace, connectedId, installationId, true));

        var disconnect =
                CompletableFuture.runAsync(inFirstOrganization(() -> disconnectGitHub(workspace, installationId)));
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
                fixtureSql.transactionsOf(workspace.getId()),
                jdbc,
                () -> connectionLifecycle.disconnect(
                        gitHubConnection(workspace, installationId), byAdmin(), gitHubStrategy));

        var suspension = CompletableFuture.runAsync(inFirstOrganization(
                () -> binding.reportSuspension(connectedWorkspace, connectedId, installationId, true)));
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
        handleOn(
                connectedWorkspace,
                connectedId,
                installations,
                installationEvent("installation.deleted", installationId));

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
        handleOn(connectedWorkspace, connectedId, installations, deleted);
        handleOn(connectedWorkspace, connectedId, installations, deleted);

        assertThat(workspaceStatus(workspace)).isEqualTo("ACTIVE");
        assertThat(stateOf(outlineConnection)).isEqualTo("ACTIVE");
        assertThat(githubState(workspace)).isEqualTo("DISCONNECTED");
    }

    @Test
    void shouldKeepTheWorkspaceWhenItReadsItsWorkFromGitLabNow() throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        long connected = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM github.organization WHERE native_id = ?", Long.class, installationId));
        WorkspaceTestFixtures.linkOrganization(workspace, connected);
        fixtureSql.transactionsOf(workspace.getId()).executeWithoutResult(status -> {
            Connection github = connections
                    .findByProviderAccount(workspace.getId(), IntegrationKind.GITHUB, Long.toString(installationId))
                    .orElseThrow();
            ConnectionFixtures.reachState(github, ConnectionState.DISCONNECTED);
            connections.saveAndFlush(github);
        });
        long organizationId = Objects.requireNonNull(WorkspaceTestFixtures.organizationOf(workspace));
        Connection gitlab = gitLabConnection(workspace);

        handleOn(
                connectedWorkspace,
                connectedId,
                installations,
                installationEvent("installation.deleted", installationId));

        assertThat(workspaceStatus(workspace)).isEqualTo("ACTIVE");
        assertThat(stateOf(gitlab)).isEqualTo("ACTIVE");
        assertThat(githubState(workspace)).isEqualTo("DISCONNECTED");
        assertThat(WorkspaceTestFixtures.organizationOf(workspace))
                .as("the erasure of the mirror would unlink the organization")
                .isEqualTo(organizationId);

        ConnectionFixtures.end(connectionLifecycle, gitlab);
        handleOn(
                connectedWorkspace,
                connectedId,
                installations,
                installationEvent("installation.deleted", installationId));

        assertThat(workspaceStatus(workspace)).isEqualTo("ACTIVE");
    }

    @Test
    void shouldEraseTheClosedWorkspaceAtItsErasureDate() throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        String subscription = "subscription-" + UUID.randomUUID();
        outlineConnection(workspace, subscription);
        handleOn(
                connectedWorkspace,
                connectedId,
                installations,
                installationEvent("installation.deleted", installationId));
        Instant eraseAfter = scheduleErasure(workspace);

        lifecycle.eraseClosedWorkspace(workspace.getId(), eraseAfter.minusSeconds(60));
        assertThat(workspaceStatus(workspace)).as("before its date").isEqualTo("SUSPENDED");

        lifecycle.eraseClosedWorkspace(workspace.getId(), eraseAfter.plusSeconds(1));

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
        handleOn(
                connectedWorkspace,
                connectedId,
                installations,
                installationEvent("installation.deleted", installationId));
        Instant eraseAfter = scheduleErasure(workspace);

        assertThat(lifecycle.eraseClosedWorkspace(workspace.getId(), eraseAfter.minusSeconds(1)))
                .isFalse();

        assertThat(jdbc.queryForObject(
                        "SELECT cancel_requested FROM review WHERE id = ?", Boolean.class, review.getId()))
                .isFalse();
    }

    /** An uninstall only ends the access of Hephaestus, so it does not wait for the resume. */
    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldCloseAPausedWorkspaceLikeAnActiveOneWhenTheSignedUninstallArrives(boolean pausedByGitHub)
            throws Exception {
        long installationId = newInstallationId();
        var organization = fixtureSql.first().bind();
        Workspace workspace = organization.call(() -> installedWorkspace(installationId));
        Connection otherTool = organization.call(() -> {
            monitors.saveAndFlush(connectedRepository(workspace, workspace.getAccountLogin() + "/app", installationId));
            if (pausedByGitHub) {
                when(appTokens.isInstallationSuspended(installationId)).thenReturn(true);
                handleOn(
                        connectedWorkspace,
                        connectedId,
                        installations,
                        installationEvent("installation.suspend", installationId));
            } else {
                lifecycle.suspendWorkspace(workspace.getWorkspaceSlug());
            }
            return outlineConnection(workspace, "subscription-" + UUID.randomUUID());
        });
        long monitored = monitoredRepositories(workspace);
        assertThat(workspaceStatus(workspace)).isEqualTo(pausedByGitHub ? "ACTIVE" : "SUSPENDED");
        assertThat(isClosed(workspace)).isFalse();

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
        Instant eraseAfter = organization.call(() -> scheduleErasure(workspace));
        assertThat(eraseAfter).isCloseTo(Instant.now().plus(Workspace.ERASURE_GRACE), within(Duration.ofMinutes(5)));
        organization.run(() -> lifecycle.eraseClosedWorkspace(workspace.getId(), eraseAfter.minusSeconds(60)));
        assertThat(monitoredRepositories(workspace)).as("before its date").isEqualTo(monitored);

        organization.run(() -> lifecycle.eraseClosedWorkspace(workspace.getId(), eraseAfter.plusSeconds(1)));

        assertThat(workspaceStatus(workspace)).isEqualTo("PURGED");
        assertThat(monitoredRepositories(workspace)).isZero();
    }

    /** GitHub reports the end of its suspension once. */
    @UnboundEntryPoint
    @Test
    void shouldEndGitHubsSuspensionAfterTheResumeWhenItsEventArrivesDuringAnAdminsPause() throws Exception {
        long installationId = newInstallationId();
        var organization = fixtureSql.first().bind();
        Workspace workspace = organization.call(() -> installedWorkspace(installationId));
        organization.run(() -> {
            binding.reportSuspension(connectedWorkspace, connectedId, installationId, true);
            lifecycle.suspendWorkspace(workspace.getWorkspaceSlug());
        });
        when(appTokens.isInstallationSuspended(installationId)).thenReturn(false);

        String delivery = UUID.randomUUID().toString();
        postSigned(delivery, installationPayload("installation.unsuspend", installationId, installationId));
        claim();

        assertThat(stateOfEvent("github-" + delivery)).isEqualTo("QUEUED");
        assertThat(providerSuspended()).isTrue();

        organization.run(() -> lifecycle.resumeWorkspace(workspace.getWorkspaceSlug()));
        handleUntilDone("github-" + delivery);

        assertThat(providerSuspended()).isFalse();
        assertThat(workspaceStatus(workspace)).isEqualTo("ACTIVE");
    }

    private boolean providerSuspended() {
        return OrganizationJobs.workspace(connectedWorkspace)
                .call(() -> fixtureSql.read(rows -> sources.findActive(connectedWorkspace)
                        .filter(ActiveConnection::paused)
                        .isPresent()));
    }

    /** One installation serves several workspaces, and an organization can install the App again for another one. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldEraseTheClosedWorkspaceWhileAnotherWorkspaceUsesTheAppOnItsAccount(boolean sameInstallation)
            throws Exception {
        long installationId = newInstallationId();
        Workspace closed = installedWorkspace(installationId);
        long otherInstallation = sameInstallation ? installationId : newInstallationId();
        String login = "uninstall-" + installationId;
        var owner = persistUser("other-" + login);
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, fixtureIdentities, owner);
        Workspace other = connectInstallation(
                createWorkspace("other-" + installationId, login, login, AccountType.ORG, owner),
                otherInstallation,
                installationId,
                login,
                GitHubAccountType.ORGANIZATION,
                null);
        handleOn(
                connectedWorkspace,
                connectedId,
                installations,
                installationEvent("installation.deleted", installationId));
        Instant due = scheduleErasure(closed).plusSeconds(1);

        assertThat(lifecycle.eraseClosedWorkspace(closed.getId(), due)).isTrue();

        assertThat(workspaceStatus(closed)).isEqualTo("PURGED");
        assertThat(workspaceStatus(other)).isEqualTo("ACTIVE");
        assertThat(githubState(other)).isEqualTo("ACTIVE");
    }

    @Test
    void shouldKeepTheClosedWorkspaceWhenTheOwnerCancelsTheErasure() throws Exception {
        long installationId = newInstallationId();
        Workspace workspace = installedWorkspace(installationId);
        handleOn(
                connectedWorkspace,
                connectedId,
                installations,
                installationEvent("installation.deleted", installationId));
        Instant eraseAfter = scheduleErasure(workspace);

        lifecycle.cancelErasure(context(workspace));
        lifecycle.eraseClosedWorkspace(workspace.getId(), eraseAfter.plusSeconds(1));

        assertThat(workspaceStatus(workspace)).isEqualTo("SUSPENDED");
        assertThat(eraseAfter(workspace)).isNull();
        assertThat(scheduleErasure(workspace))
                .as("a new confirmation sets a new date")
                .isAfter(eraseAfter);
    }

    @Test
    void shouldRefuseAnErasureDateForAWorkspaceThatIsNotClosed() throws Exception {
        Workspace workspace = installedWorkspace(newInstallationId());

        assertThatThrownBy(() -> lifecycle.scheduleErasure(context(workspace)))
                .isInstanceOf(WorkspaceLifecycleViolationException.class);
        assertThat(eraseAfter(workspace)).isNull();
    }

    /** Another thread does not inherit the organization of the caller. */
    private Runnable inFirstOrganization(Runnable call) {
        var organization = fixtureSql.first();
        return () -> organization.bind().run(call);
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

    /** Claims one event as the claimers do, which choose the organization first. */
    private void claim() {
        fixtureSql.first().bind().run(consumer::claimAndHandle);
    }

    /** Handles the stored event. */
    private void handleUntilDone(String deliveryKey) {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            claim();
            assertThat(stateOfEvent(deliveryKey)).isEqualTo("DONE");
        });
    }

    private @Nullable String stateOfEvent(String deliveryKey) {
        return jdbc.queryForObject(
                "SELECT state FROM provider_event WHERE delivery_key = ?", String.class, deliveryKey);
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

    private static long newInstallationId() {
        return Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 1_000_000_000L) + 1;
    }

    /** GitHub reports a new installation on the organization of {@link #installedWorkspace}. */
    private long connectedWorkspace;

    private long connectedId;

    private Workspace installedWorkspace(long id) {
        return installedWorkspace(id, GitHubAccountType.ORGANIZATION);
    }

    private Workspace installedWorkspace(long id, GitHubAccountType type) {
        var workspace = workspaceWithInstallation(id, id, "uninstall-" + id, type, null);
        connectedWorkspace = workspace.getId();
        connectedId = WorkspaceTestFixtures.sourceId(connectedWorkspace);
        return workspace;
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
        return Objects.requireNonNull(fixtureSql
                .transactionsOf(workspace.getId())
                .execute(status -> {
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

        return Objects.requireNonNull(fixtureSql
                .transactionsOf(workspace.getId())
                .execute(status -> {
                    Connection connection = new Connection(workspace.getId(), IntegrationKind.OUTLINE, config);
                    connection.setCredentials(new BearerToken("outline-token", null), converter);
                    ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
                    Connection saved = connections.saveAndFlush(connection);
                    connectionWebhooks.replace(
                            saved,
                            WebhookSet.NONE,
                            ConnectionWebhookFixtures.subscription(subscription, key + "/" + route));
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
        var event = (ObjectNode) objectMapper.readTree(new ClassPathResource("integrations/github/" + name + ".json")
                .getContentAsString(StandardCharsets.UTF_8));
        var installation = (ObjectNode) event.get("installation");
        installation.put("id", installationId);
        // Its own account, so no workspace of an earlier test claims the installation.
        ((ObjectNode) installation.get("account")).put("id", accountId).put("login", "uninstall-" + accountId);
        return event;
    }
}
