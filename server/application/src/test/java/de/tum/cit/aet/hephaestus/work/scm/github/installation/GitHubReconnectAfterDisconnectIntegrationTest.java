package de.tum.cit.aet.hephaestus.work.scm.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.connections.api.ConnectWorkspace;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.inbox.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.connections.oauth.OAuthBrowserBinding;
import de.tum.cit.aet.hephaestus.connections.oauth.OAuthStateService;
import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.github.app.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.work.scm.github.app.GitHubAppUserAuthorizationClient;
import de.tum.cit.aet.hephaestus.work.scm.github.app.GitHubAppUserAuthorizationClient.UserInstallation;
import de.tum.cit.aet.hephaestus.work.scm.github.connect.GitHubConnectionStrategy;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.adoption.GitHubInstallationAccountKind;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.adoption.GitHubInstallationRequestStatus;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.adoption.GitHubInstallationRequests;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.dto.GitHubInstallationEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.dto.GitHubInstallationEventDTO.GitHubAccountDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.dto.GitHubInstallationEventDTO.GitHubInstallationDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.lifecycle.GitHubInstallationLifecycle;
import de.tum.cit.aet.hephaestus.work.scm.github.lifecycle.GitHubInstallationProvisioning;
import de.tum.cit.aet.hephaestus.work.scm.github.workspace.GitHubInstallationReconciler;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceService;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/**
 * An admin disconnected GitHub and connects it again. GitHub reports the new installation twice, in any order: as the
 * {@code installation.created} webhook and as the admin's return to the OAuth callback.
 */
class GitHubReconnectAfterDisconnectIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private OAuthStateService states;

    @Autowired
    private GitHubAppUserAuthorizationClient userAuthorization;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectWorkspace connect;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private GitHubConnectionStrategy strategy;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ProvisioningListener provisioningListener;

    @Autowired
    private OrganizationService organizationService;

    @Autowired
    private IdentityProviderLookup providerLookup;

    @Autowired
    private EventPayloadDeserializer deserializer;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private GitHubInstallationRequests installationRequests;

    @Autowired
    private GitHubInstallationLifecycle installationLifecycle;

    @Autowired
    private GitHubInstallationProvisioning provisioning;

    @Autowired
    private WorkspaceService workspaceService;

    @Autowired
    private WorkspaceScopeFilter scopeFilter;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private IdentityRepository identities;

    /** The account that has the app installed. */
    private record GitHubAccount(long id, String login, String type) {}

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
    }

    @AfterEach
    void tearDown() {
        reset(userAuthorization);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Organization", "User"})
    void shouldConnectTheSameWorkspaceWhenTheWebhookArrivesBeforeTheCallback(String accountType) {
        var admin = admin();
        var account = account(accountType, admin);
        var workspace = disconnectedWorkspace(admin, account);
        long installation = newId();
        String state = states.issue(workspace.getId(), IntegrationKind.GITHUB, accountId(admin))
                .value();

        deliver(created(installation, account));
        assertThat(workspaces.findByInstallationId(installation))
                .as("the installation waits for a person")
                .isEmpty();
        URI landing = callback(state, installation, account);

        assertConnected(workspace, installation, account, landing);
        assertThat(status(installation)).contains(GitHubInstallationRequestStatus.ADOPTED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Organization", "User"})
    void shouldConnectTheSameWorkspaceWhenTheCallbackArrivesBeforeTheWebhook(String accountType) {
        var admin = admin();
        var account = account(accountType, admin);
        var workspace = disconnectedWorkspace(admin, account);
        long installation = newId();
        String state = states.issue(workspace.getId(), IntegrationKind.GITHUB, accountId(admin))
                .value();

        URI landing = callback(state, installation, account);
        deliver(created(installation, account));

        assertConnected(workspace, installation, account, landing);
        if ("Organization".equals(accountType)) {
            assertThat(workspaces.findById(workspace.getId()))
                    .as("the webhook links the organization that the disconnect unlinked")
                    .map(Workspace::getOrganizationId)
                    .isPresent();
        }
    }

    private enum FirstReport {
        WEBHOOK,
        CALLBACK
    }

    /** The history goes before each report, so a decision that needs it fails here. */
    @ParameterizedTest
    @EnumSource(FirstReport.class)
    void shouldEndTheSameWithoutTheHistoryWhicheverReportArrivesFirst(FirstReport first) {
        var admin = admin();
        var account = account("Organization", admin);
        var workspace = disconnectedWorkspace(admin, account);
        long earlier = Long.parseLong(Objects.requireNonNull(
                connections.findByWorkspaceId(workspace.getId()).getFirst().getInstanceKey()));
        long installation = newId();
        String state = states.issue(workspace.getId(), IntegrationKind.GITHUB, accountId(admin))
                .value();

        forgetHistory(workspace);
        if (first == FirstReport.WEBHOOK) deliver(created(installation, account));
        forgetHistory(workspace);
        URI landing = callback(state, installation, account);
        forgetHistory(workspace);
        if (first == FirstReport.CALLBACK) deliver(created(installation, account));
        assertConnected(workspace, installation, account, landing);

        forgetHistory(workspace);
        provisioningListener.onInstallationDeleted(earlier);
        deliver(created(installation, account));
        restart(installation, account);

        assertConnected(workspace, installation, account, landing);
        assertThat(workspaces.findById(workspace.getId()))
                .map(Workspace::getStatus)
                .contains(Workspace.WorkspaceStatus.ACTIVE);

        forgetHistory(workspace);
        provisioningListener.onInstallationDeleted(installation);
        forgetHistory(workspace);
        deliver(created(installation, account));

        assertThat(connections.findActive(workspace.getId(), IntegrationKind.GITHUB))
                .isEmpty();
        var closed = workspaces.findById(workspace.getId()).orElseThrow();
        assertThat(closed.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
        assertThat(closed.getClosingAt()).isNotNull();
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(account.login()))
                .extracting(Workspace::getId)
                .containsExactly(workspace.getId());
    }

    @Test
    void shouldLeaveNothingToConnectWhenGitHubRemovesAnInstallationThatWaits() {
        var admin = admin();
        var account = account("Organization", admin);
        disconnectedWorkspace(admin, account);
        long installation = newId();
        deliver(created(installation, account));
        assertThat(status(installation)).contains(GitHubInstallationRequestStatus.PENDING);

        provisioningListener.onInstallationDeleted(installation);

        assertThat(status(installation)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Organization", "User"})
    void shouldRecognizeTheAccountByItsIdWhenItsLoginChanged(String accountType) {
        var admin = admin();
        var account = account(accountType, admin);
        disconnectedWorkspace(admin, account);
        long renamed = newId();
        long stranger = newId();

        deliver(created(renamed, new GitHubAccount(account.id(), "renamed-" + newId(), account.type())));
        deliver(created(stranger, new GitHubAccount(newId(), account.login(), account.type())));

        assertThat(workspaces.findByInstallationId(renamed))
                .as("the account of the disconnected workspace")
                .isEmpty();
        assertThat(status(renamed)).contains(GitHubInstallationRequestStatus.PENDING);
        assertThat(workspaces.findByInstallationId(stranger))
                .as("another account that has the login now")
                .isPresent();
    }

    @Test
    void shouldCreateAWorkspaceForAPersonalAccountWhoseWorkspaceGitHubsUninstallClosed() {
        var account = account("User", admin());
        long first = newId();
        deliver(created(first, account));
        var closed = workspaces.findByInstallationId(first).orElseThrow();
        provisioningListener.onInstallationDeleted(first);
        long next = newId();

        deliver(created(next, account));

        assertThat(workspaces.findByInstallationId(next))
                .map(Workspace::getId)
                .isPresent()
                .get()
                .isNotEqualTo(closed.getId());
    }

    @Test
    void shouldLetTheWebhookWaitForThePersonWhoIsConnectingTheInstallation() throws Exception {
        var admin = admin();
        var account = account("User", admin);
        var workspace = disconnectedWorkspace(admin, account);
        long installation = newId();

        connectWhile(() -> deliver(created(installation, account)), workspace, installation, account);

        assertThat(workspaces.findAllByAccountLoginIgnoreCase(account.login()))
                .extracting(Workspace::getId)
                .containsExactly(workspace.getId());
        assertThat(status(installation)).contains(GitHubInstallationRequestStatus.ADOPTED);
    }

    @Test
    void shouldCloseTheWorkspaceWhenGitHubRemovesTheInstallationThatAPersonIsConnecting() throws Exception {
        var admin = admin();
        var account = account("Organization", admin);
        var workspace = disconnectedWorkspace(admin, account);
        long installation = newId();
        deliver(created(installation, account));

        connectWhile(() -> provisioningListener.onInstallationDeleted(installation), workspace, installation, account);

        assertThat(connections.findActive(workspace.getId(), IntegrationKind.GITHUB))
                .isEmpty();
        assertThat(workspaces.findById(workspace.getId()))
                .map(Workspace::getStatus)
                .contains(Workspace.WorkspaceStatus.SUSPENDED);
    }

    @Test
    void shouldKeepAnInstallationWaitingWhileItsWorkspaceIsSuspended() {
        var admin = admin();
        var account = account("Organization", admin);
        var workspace = disconnectedWorkspace(admin, account);
        long installation = newId();
        deliver(created(installation, account));
        lifecycle.suspendWorkspace(workspace.getWorkspaceSlug());

        deliver(created(installation, account));

        assertThat(workspaces.findByInstallationId(installation)).isEmpty();
        assertThat(status(installation)).contains(GitHubInstallationRequestStatus.PENDING);
    }

    @Test
    void shouldCreateNoWorkspaceForAnInstallationThatAnInstanceAdminDeclined() {
        var account = account("Organization", admin());
        long installation = newId();
        transactions.executeWithoutResult(status -> installationRequests.recordPending(
                installation, account.id(), account.login(), GitHubInstallationAccountKind.ORGANIZATION));
        jdbc.update(
                "UPDATE github_installation_request SET status = 'DECLINED', decided_at = now() WHERE installation_id = ?",
                installation);

        deliver(created(installation, account));

        assertThat(workspaces.findByInstallationId(installation)).isEmpty();
        assertThat(status(installation)).contains(GitHubInstallationRequestStatus.DECLINED);
    }

    @Test
    void shouldRecordAnInstallationWhoseConnectionEndedBeforeInstallationsWereRecorded() {
        var admin = admin();
        var account = account("User", admin);
        var workspace = disconnectedWorkspace(admin, account);
        jdbc.update("DELETE FROM github_installation_request WHERE workspace_id = ?", workspace.getId());
        long first = Long.parseLong(connections.findByWorkspaceId(workspace.getId()).stream()
                .map(Connection::getInstanceKey)
                .filter(Objects::nonNull)
                .findFirst()
                .orElseThrow());

        deliver(created(first, account));
        long installation = newId();
        deliver(created(installation, account));

        assertThat(status(installation)).contains(GitHubInstallationRequestStatus.PENDING);
        assertThat(workspaces.findByInstallationId(installation)).isEmpty();
    }

    /** Starts {@code other} while a person's connection holds the installation, and ends when both have finished. */
    private void connectWhile(Runnable other, Workspace workspace, long installation, GitHubAccount account)
            throws Exception {
        var thread = Executors.newSingleThreadExecutor();
        try {
            Future<?> waiting = Objects.requireNonNull(transactions.execute(status -> {
                copies.holdForCapture();
                installationRequests.hold(installation);
                int backend = Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                Future<?> started = thread.submit(other);
                await().atMost(Duration.ofSeconds(30)).pollInSameThread().until(() -> {
                    assertThat(started.isDone())
                            .as("it must wait for the person")
                            .isFalse();
                    return Boolean.TRUE.equals(jdbc.queryForObject(
                            "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                            Boolean.class,
                            backend));
                });
                connect.toInstallation(
                        workspace.getId(), 1L, installation, account.login(), "connected-by-a-person-" + installation);
                installationRequests.bindRecorded(installation, workspace.getId());
                return started;
            }));
            waiting.get(30, TimeUnit.SECONDS);
        } finally {
            thread.shutdownNow();
        }
    }

    private void assertConnected(Workspace workspace, long installation, GitHubAccount account, URI landing) {
        assertThat(landing).as("what the admin sees").hasParameter("status", "success");
        assertThat(workspaces.findByInstallationId(installation))
                .as("the installation belongs to the workspace that the admin reconnected")
                .map(Workspace::getId)
                .contains(workspace.getId());
        assertThat(connections.findActive(workspace.getId(), IntegrationKind.GITHUB))
                .map(Connection::getInstanceKey)
                .contains(Long.toString(installation));
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(account.login()))
                .as("no second workspace")
                .extracting(Workspace::getId)
                .containsExactly(workspace.getId());
    }

    private User admin() {
        User admin = persistUser("reconnect-" + newId());
        // An OAuth state is valid only for an active account.
        TestUserFactory.ensureAccountForUser(accountRepository, identities, admin);
        return admin;
    }

    private static GitHubAccount account(String type, User admin) {
        return "User".equals(type)
                ? new GitHubAccount(admin.getNativeId(), admin.getLogin(), type)
                : new GitHubAccount(newId(), "reconnect-org-" + newId(), type);
    }

    /** A workspace that its first installation created, and that its admin then disconnected from GitHub. */
    private Workspace disconnectedWorkspace(User admin, GitHubAccount account) {
        long first = newId();
        deliver(created(first, account));
        var workspace = workspaces.findByInstallationId(first).orElseThrow();
        ensureMembership(workspace, admin, Membership.WorkspaceRole.OWNER);
        var connection = connections
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        connectionLifecycle.disconnect(
                connection,
                Cause.byAccount("DISCONNECT", "ADMIN", null, UUID.randomUUID().toString(), null),
                strategy);
        return workspace;
    }

    private void forgetHistory(Workspace workspace) {
        jdbc.update("DELETE FROM connection_audit WHERE workspace_id = ?", workspace.getId());
    }

    /** The server start, which reads the installations of the app from GitHub. */
    private void restart(long installation, GitHubAccount account) {
        var appTokens = mock(GitHubAppTokenService.class);
        when(appTokens.isConfigured()).thenReturn(true);
        when(appTokens.generateAppJWT()).thenReturn("app-jwt");
        String installations = """
                [{"id":%d,"repository_selection":"selected","account":{"id":%d,"login":"%s","type":"%s"}}]
                """.formatted(installation, account.id(), account.login(), account.type());
        var github = WebClient.builder()
                .exchangeFunction(request -> Mono.just(ClientResponse.create(HttpStatus.OK)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                        .body(
                                request.url().getPath().endsWith("/installations")
                                        ? installations
                                        : "{\"id\":1,\"name\":\"Hephaestus\",\"slug\":\"hephaestus\"}")
                        .build()));
        new GitHubInstallationReconciler(
                        appTokens,
                        installationLifecycle,
                        provisioning,
                        workspaceService,
                        scopeFilter,
                        installationRequests,
                        github)
                .reconcile();
    }

    private Optional<GitHubInstallationRequestStatus> status(long installation) {
        return Objects.requireNonNull(transactions.execute(status -> installationRequests.status(installation)));
    }

    /** The webhook as the inbox delivers it. GitHub reports the installation as active. */
    private void deliver(GitHubInstallationEventDTO event) {
        new GitHubInstallationMessageHandler(
                        provisioningListener,
                        organizationService,
                        mock(GitHubAppTokenService.class),
                        providerLookup,
                        deserializer,
                        transactions)
                .dispatchEvent(event, Instant.now());
    }

    private static GitHubInstallationEventDTO created(long installation, GitHubAccount account) {
        return new GitHubInstallationEventDTO(
                "created",
                new GitHubInstallationDTO(
                        installation,
                        1L,
                        account.type(),
                        "all",
                        Map.of(),
                        List.of(),
                        new GitHubAccountDTO(account.id(), account.login(), account.type(), "")),
                List.of(),
                null);
    }

    /** The admin returns from GitHub in the browser that started the connection. */
    private URI callback(String state, long installation, GitHubAccount account) {
        when(userAuthorization.exchangeCode("code-1")).thenReturn("ghu_user");
        when(userAuthorization.findAccessibleInstallation("ghu_user", installation))
                .thenReturn(Optional.of(new UserInstallation(
                        installation, account.type(), new UserInstallation.Account(account.id(), account.login()))));
        when(userAuthorization.ownsOrganization("ghu_user", account.login())).thenReturn(true);
        when(userAuthorization.userId("ghu_user")).thenReturn(account.id());
        return Objects.requireNonNull(webTestClient
                .get()
                .uri(uri -> uri.path("/oauth/callback/github")
                        .queryParam("state", state)
                        .queryParam("code", "code-1")
                        .queryParam("installation_id", installation)
                        .queryParam("setup_action", "install")
                        .build())
                .cookie(OAuthBrowserBinding.cookieName(state), OAuthBrowserBinding.cookieValue(state))
                .accept(MediaType.TEXT_HTML)
                .exchange()
                .expectStatus()
                .isFound()
                .returnResult(Void.class)
                .getResponseHeaders()
                .getLocation());
    }

    private static long newId() {
        return ThreadLocalRandom.current().nextLong(1_000_000, Integer.MAX_VALUE);
    }
}
