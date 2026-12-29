package de.tum.cit.aet.hephaestus.connections.provider.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectAttempt;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionCompletion;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProvisioning;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.connections.connection.oauth.OAuthStateProperties;
import de.tum.cit.aet.hephaestus.connections.connection.oauth.OAuthStateService;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubAppCallsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService.AppInstallation;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallationEventDTO.GitHubAccountDTO;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallationEventDTO.GitHubInstallationDTO;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.testconfig.DuePublications;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.StubInstallationRepositoryListing;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.github.check.GitHubHeadCheckRunsReread;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.InstallationRepositoryListing.InstallationRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.issuedependency.GitHubIssueDependencySyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.issuetype.GitHubIssueTypeSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.subissue.GitHubSubIssueSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.sync.GitHubDataSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.sync.GitHubDeletionSweepService;
import de.tum.cit.aet.hephaestus.work.scm.github.team.GitHubTeamSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabInitializationService;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceActivationService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceStartupListener;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceResumedEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.AccountWorkspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProvisioningHook;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.core.task.support.TaskExecutorAdapter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import reactor.core.publisher.Mono;

/** Every way to a source connection starts exactly one sync of the workspace. */
@MockitoBean(
        types = {
            GitHubDataSyncService.class,
            GitHubDeletionSweepService.class,
            GitHubHeadCheckRunsReread.class,
            GitHubIssueDependencySyncService.class,
            GitHubIssueTypeSyncService.class,
            GitHubSubIssueSyncService.class,
            GitHubTeamSyncService.class,
            GitLabInitializationService.class
        })
class GitHubFirstSyncIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String INITIAL = "INITIAL";

    /** The check of a new connection asks this server about the token. A reserved name reaches no real host. */
    private static final String GITLAB = "https://first-sync.gitlab.example.test";

    @TestBean(name = "monitoringExecutor")
    private AsyncTaskExecutor monitoringExecutor;

    static AsyncTaskExecutor monitoringExecutor() {
        return new TaskExecutorAdapter(new SyncTaskExecutor());
    }

    @MockitoSpyBean
    private GitHubAppTokenService appTokens;

    @Autowired
    private GitHubDataSyncService dataSync;

    @Autowired
    private GitLabInitializationService gitLabInitialization;

    @Autowired
    private AccountWorkspaces accountWorkspaces;

    @Autowired
    private StubInstallationRepositoryListing repositories;

    @Autowired
    private GitHubInstallationEventHandler handler;

    @Autowired
    private GitHubInstallationBinding binding;

    @Autowired
    private GitHubInstallations installations;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private ConnectionCompletion callbacks;

    @Autowired
    private OAuthStateService states;

    @Autowired
    private OAuthStateProperties stateProperties;

    @Autowired
    private GitHubPendingInstallationJob pendingInstallations;

    @Autowired
    private ConnectionProvisioning connect;

    @Autowired
    private WorkspaceActivationService activation;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private FailedEventPublications failedPublications;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private RecordedConnections recordedConnections;

    @Autowired
    private ActiveConnections sources;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WebTestClient client;

    private long installationId;
    private long accountId;
    private String login = "";

    @BeforeEach
    void setUp() {
        ensureGitHubProvider();
        installationId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        accountId = ThreadLocalRandom.current().nextLong(1_000_000, Integer.MAX_VALUE);
        login = "acme-" + accountId;
        gitHubLists("app");
    }

    @AfterEach
    void tearDown() {
        repositories.reset();
    }

    @Test
    void shouldSyncOnceWhenTheWebhookConnectsTheInstallation() throws Exception {
        event("created", false);

        assertJobs(connected(), INITIAL);
        verify(dataSync).syncAllRepositories(eq(connected()), any());
    }

    @Test
    void shouldSyncOnceWhenAPersonConnectsBeforeTheWebhook() throws Exception {
        Workspace workspace = workspace();

        connectedByAPerson(workspace);
        event("created", false);

        assertThat(connected()).isEqualTo(workspace.getId());
        assertJobs(workspace.getId(), INITIAL);
        verify(dataSync).syncAllRepositories(eq(workspace.getId()), any());
    }

    @Test
    void shouldSyncOnceWhenAnInstanceAdminAdoptsTheInstallation() throws Exception {
        transactions.executeWithoutResult(status ->
                installations.recordPending(installationId, accountId, login, GitHubAccountType.ORGANIZATION));
        gitHubHasTheInstallation();
        Account admin = persistInstanceAdmin("Adopting admin");

        client.post()
                .uri("/admin/github-installations/{id}/adopt", installationId)
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + admin.getId()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertJobs(connected(), INITIAL);
    }

    @Test
    void shouldSyncOnceWhenAConnectAttemptElsewhereEndedWithoutTheInstallation() throws Exception {
        String elsewhere = "elsewhere-" + accountId;
        var admin = persistUser(elsewhere);
        long attempting = createWorkspace(elsewhere, elsewhere, elsewhere, AccountType.ORG, admin)
                .getId();
        states.issue(attempting, IntegrationKind.GITHUB, accountId(admin));
        event("created", false);
        assertThat(recordedConnections.findInstallationWorkspaceId(installationId))
                .isEmpty();
        jdbc.update(
                "UPDATE oauth_state_nonce SET issued_at = now() - make_interval(secs => ?) WHERE workspace_id = ?",
                (double) stateProperties.ttl().plusMinutes(3).toSeconds(),
                attempting);
        gitHubHasTheInstallation();

        ScheduledLocks.free(jdbc, GitHubPendingInstallationJob.class, "decidePending");
        pendingInstallations.decidePending();

        assertJobs(connected(), INITIAL);
    }

    @Test
    void shouldConnectAndSyncOnceWhenAnInstallationThatWasCreatedSuspendedIsReleased() throws Exception {
        event("created", true);
        assertThat(recordedConnections.findInstallationWorkspaceId(installationId))
                .isEmpty();

        event("unsuspend", false);

        assertJobs(connected(), INITIAL);
    }

    /** The end of the pause has its own sync, because it activates no connection. */
    @Test
    void shouldSyncOnceMoreWhenGitHubReleasesAConnectedWorkspace() throws Exception {
        event("created", false);
        assertJobs(connected(), INITIAL);
        event("suspend", true);

        event("unsuspend", false);

        assertJobs(connected(), INITIAL, INITIAL);
    }

    /** GitHub sends no event about the repositories while it suspends the installation. */
    @Test
    void shouldMonitorTheRepositoriesOfTheInstallationWhenGitHubReleasesTheWorkspace() throws Exception {
        event("created", false);
        assertJobs(connected(), INITIAL);
        assertThat(monitored()).containsExactly(login + "/app");
        event("suspend", true);
        gitHubLists("website");

        event("unsuspend", false);

        assertJobs(connected(), INITIAL, INITIAL);
        assertThat(monitored()).containsExactly(login + "/website");
    }

    /** The release finds the workspace paused by its admin and starts no sync, so the admin's resume starts it. */
    @Test
    void shouldMonitorTheRepositoriesOfTheInstallationWhenAnAdminResumesTheWorkspaceAfterGitHub() throws Exception {
        event("created", false);
        assertJobs(connected(), INITIAL);
        String slug = workspaces.findById(connected()).orElseThrow().getWorkspaceSlug();
        lifecycle.suspendWorkspace(slug);
        event("suspend", true);
        gitHubLists("website");
        event("unsuspend", false);
        assertJobs(connected(), INITIAL);
        assertThat(monitored()).containsExactly(login + "/app");

        lifecycle.resumeWorkspace(slug);

        assertJobs(connected(), INITIAL, INITIAL);
        verify(dataSync, times(2)).syncAllRepositories(eq(connected()), any());
        assertThat(monitored()).containsExactly(login + "/website");
    }

    @Test
    void shouldRequestTheRosterAfterAWaitingBackfillOnResume() throws Exception {
        event("created", false);
        long id = connected();
        String slug = workspaces.findById(id).orElseThrow().getWorkspaceSlug();
        jdbc.update("""
                INSERT INTO sync_job (workspace_id, connection_id, kind, type, trigger_source, status, created_at, cancel_requested)
                SELECT workspace_id, connection_id, kind, 'BACKFILL', 'MANUAL', 'PENDING', now(), false
                FROM sync_job WHERE workspace_id = ?
                """, id);
        lifecycle.suspendWorkspace(slug);
        lifecycle.resumeWorkspace(slug);
        assertJobs(id, INITIAL, "BACKFILL");

        jdbc.update(
                "UPDATE sync_job SET status = 'SUCCEEDED', finished_at = now() WHERE workspace_id = ? AND type = 'BACKFILL'",
                id);
        var retry = ResubmissionOptions.defaults().withMinAge(Duration.ZERO);
        try (var _ = RunningMigration.start(dataSource)) {
            DuePublications.age(jdbc, WorkspaceResumedEvent.class);
            failedPublications.resubmit(retry);
            assertJobs(id, INITIAL, "BACKFILL");
        }
        DuePublications.age(jdbc, WorkspaceResumedEvent.class);
        failedPublications.resubmit(retry);

        assertJobs(id, INITIAL, "BACKFILL", INITIAL);
        verify(dataSync, times(2)).syncAllRepositories(eq(id), any());
    }

    /** The resume makes the workspace active, but its sync cannot start before GitHub ends the suspension. */
    @Test
    void shouldSyncOnlyWhenGitHubReleasesTheConnectionAfterAnAdminResumedTheWorkspace() throws Exception {
        event("created", false);
        assertJobs(connected(), INITIAL);
        String slug = workspaces.findById(connected()).orElseThrow().getWorkspaceSlug();
        event("suspend", true);
        lifecycle.suspendWorkspace(slug);

        lifecycle.resumeWorkspace(slug);
        assertJobs(connected(), INITIAL);

        event("unsuspend", false);
        assertJobs(connected(), INITIAL, INITIAL);
    }

    @Test
    void shouldSyncOnceWhenTheServerStartFindsANewInstallation() throws Exception {
        doReturn(true).when(appTokens).isAppConfigured();
        doReturn(false).when(appTokens).isInstallationSuspended(installationId);

        startServer(reconciler());

        assertJobs(connected(), INITIAL);
    }

    @Test
    void shouldNotStartAnotherSyncWhenTheServerStartsWithAnActiveConnection() throws Exception {
        event("created", false);
        assertJobs(connected(), INITIAL);

        startServer();

        assertJobs(connected(), INITIAL);
    }

    /** GitHub ended the suspension while no server ran. The end of the pause has its own sync, so the start adds none. */
    @Test
    void shouldSyncOnceMoreWhenTheServerStartReleasesAPausedWorkspace() throws Exception {
        event("created", false);
        assertJobs(connected(), INITIAL);
        event("suspend", true);
        doReturn(true).when(appTokens).isAppConfigured();
        doReturn(false).when(appTokens).isInstallationSuspended(installationId);

        startServer(reconciler());

        assertJobs(connected(), INITIAL, INITIAL);
    }

    @Test
    void shouldSyncOnceWhenTheServerStartConnectsAWorkspaceWithAGitHubToken() throws Exception {
        Workspace workspace = workspace();

        startServer(new TokenBootstrap(() ->
                connect.withToken(workspace.getId(), new GitHubPatConfig(null), login, "token", "bootstrap-" + login)));

        assertJobs(workspace.getId(), INITIAL);
        verify(dataSync).syncAllRepositories(eq(workspace.getId()), any());
        assertThat(jdbc.queryForList(
                        "SELECT actor_ref FROM connection_audit WHERE workspace_id = ?"
                                + " AND event_type = 'PAT_PROVISIONED' AND actor_kind = 'SYSTEM' AND actor_account_id IS NULL",
                        String.class,
                        workspace.getId()))
                .containsExactly("connection-provisioner");
    }

    /** The first read records the job of GitLab. The start of the server adds none. */
    @Test
    void shouldInitializeOnceWhenTheServerStartConnectsAWorkspaceWithAGitLabToken() throws Exception {
        Workspace workspace = workspace();

        startServer(new TokenBootstrap(() -> connect.withToken(
                workspace.getId(), new GitLabConfig(GITLAB, accountId, null), login, "token", "bootstrap-" + login)));

        assertJobs(workspace.getId(), INITIAL);
        verify(gitLabInitialization).syncNewConnection(eq(workspace.getId()), any());
        verify(dataSync, never()).syncAllRepositories(anyLong(), any());
    }

    /** The person's connection was checked at GitHub before the suspension, and it commits after the event. */
    @Test
    void shouldRecordTheSuspensionWhenGitHubSuspendsTheInstallationWhileAPersonConnectsIt() {
        doReturn(true).when(appTokens).isAppConfigured();
        Workspace workspace = workspace();
        event("suspend", true);

        connectedByAPerson(workspace);

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() ->
                        assertThat(sources.providerSuspended(workspace.getId())).isTrue());
        awaitStatus(workspace, WorkspaceStatus.ACTIVE);
    }

    @Test
    void shouldRecordNoSuspensionWhenItEndsBeforeItsReport() {
        doReturn(true).when(appTokens).isAppConfigured();
        Workspace workspace = workspace();
        doReturn(true, false).when(appTokens).isInstallationSuspended(installationId);

        connectedByAPerson(workspace);

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> verify(appTokens, times(2)).isInstallationSuspended(installationId));
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() ->
                        assertThat(sources.providerSuspended(workspace.getId())).isFalse());
    }

    @Test
    void shouldCloseTheWorkspaceWhenGitHubRemovesTheInstallationBeforeTheConnectionCommits() {
        doReturn(true).when(appTokens).isAppConfigured();
        Workspace workspace = workspace();
        binding.end(installationId);
        doThrow(new InstallationNotFoundException(installationId))
                .when(appTokens)
                .isInstallationSuspended(installationId);
        // The removal of the ended connection asks for the installation too.
        doThrow(new InstallationNotFoundException(installationId))
                .when(appTokens)
                .installation(installationId);

        connectedByAPerson(workspace);

        awaitStatus(workspace, WorkspaceStatus.SUSPENDED);
        assertThat(workspaces.findById(workspace.getId()).orElseThrow().getClosingAt())
                .isNotNull();
    }

    private void awaitStatus(Workspace workspace, WorkspaceStatus status) {
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(workspaces.findById(workspace.getId()))
                        .map(Workspace::getStatus)
                        .contains(status));
    }

    private void event(String action, boolean suspended) {
        doReturn(suspended).when(appTokens).isInstallationSuspended(installationId);
        handle(
                handler,
                new GitHubInstallationEventDTO(
                        action,
                        new GitHubInstallationDTO(
                                installationId,
                                7L,
                                "Organization",
                                List.of(),
                                List.of(),
                                new GitHubAccountDTO(accountId, login, "Organization", "https://example.com/acme.png"),
                                null),
                        List.of()));
    }

    /** The installation covers only this repository. */
    private void gitHubLists(String name) {
        long repository = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        repositories.returns(List.of(new InstallationRepository(repository, login + "/" + name, name, false)));
    }

    private List<@Nullable String> monitored() {
        return jdbc.queryForList(
                "SELECT name_with_owner FROM repository_to_monitor WHERE workspace_id = ?", String.class, connected());
    }

    private void gitHubHasTheInstallation() {
        doReturn(new AppInstallation(
                        installationId,
                        "Organization",
                        new AppInstallation.Account(accountId, login, null),
                        null,
                        null))
                .when(appTokens)
                .installation(installationId);
    }

    private void connectedByAPerson(Workspace workspace) {
        var installation = new InstallationData(
                installationId, accountId, login, GitHubAccountType.ORGANIZATION, null, List.of(), null);
        callbacks.completeFirstConnection(
                new ConnectAttempt(workspace.getId(), IntegrationKind.GITHUB, Instant.now(), ownerOf(workspace)),
                new VerifiedInstallation(installation).completed(appTokens.appId()));
    }

    private Workspace workspace() {
        User owner = persistUser("owner-" + accountId);
        // Only an active account may connect a tool, so the owner has signed in.
        TestUserFactory.ensureAccountForUser(accountRepository, identities, owner);
        return createWorkspace(login, login, login, AccountType.ORG, owner);
    }

    private long connected() {
        return recordedConnections
                .findInstallationWorkspaceId(installationId)
                .flatMap(workspaces::findById)
                .orElseThrow()
                .getId();
    }

    private void startServer(WorkspaceProvisioningHook... hooks) {
        new WorkspaceStartupListener(activation, monitoringExecutor, List.of(hooks)).onApplicationReady();
    }

    /** GitHub lists the one installation. */
    private GitHubInstallationReconciler reconciler() {
        String installation = """
                [{"id": %d, "repository_selection": "all", "suspended_at": null,
                  "account": {"id": %d, "login": "%s", "type": "Organization"}}]
                """.formatted(installationId, accountId, login);
        ExchangeFilterFunction github = (request, _) -> Mono.just(ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(
                        request.url().getPath().endsWith("/installations")
                                ? installation
                                : "{\"id\":7,\"name\":\"Hephaestus\",\"slug\":\"hephaestus\"}")
                .build());
        return new GitHubInstallationReconciler(
                appTokens, binding, accountWorkspaces, GitHubAppCallsFixture.over(github));
    }

    /** The shared test executor runs the requested syncs inline. */
    private void assertJobs(long workspaceId, String... types) {
        assertThat(jdbc.queryForList(
                        "SELECT type FROM sync_job WHERE workspace_id = ? ORDER BY id", String.class, workspaceId))
                .containsExactly(types);
    }

    /** The bootstrap by a configured token, which connects the workspace in its own transaction. */
    private final class TokenBootstrap implements WorkspaceProvisioningHook {
        private final Runnable connection;

        private TokenBootstrap(Runnable connection) {
            this.connection = connection;
        }

        @Override
        public void reconcile() {
            transactions.executeWithoutResult(status -> connection.run());
        }
    }
}
