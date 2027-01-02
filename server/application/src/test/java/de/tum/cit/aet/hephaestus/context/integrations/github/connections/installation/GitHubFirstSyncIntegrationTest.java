package de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectAttempt;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionCompletion;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.AppInstallations;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation.GitHubInstallationEventDTO.GitHubAccountDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation.GitHubInstallationEventDTO.GitHubInstallationDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.check.GitHubHeadCheckRunsReread;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHRepositoryPermission;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation.InstallationRepositoryListing.InstallationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuedependency.GitHubIssueDependencySyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuetype.GitHubIssueTypeSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.subissue.GitHubSubIssueSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.GitHubTeamSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.GitHubDataSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.GitHubDeletionSweepService;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress.GitHubSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventConsumer;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver.Reception.Stored;
import de.tum.cit.aet.hephaestus.context.sync.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceResumedEvent;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.DuePublications;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.testconfig.StubInstallationRepositoryListing;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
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
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Every way to a source connection starts exactly one sync of the workspace. */
@MockitoBean(
        types = {
            GitHubDataSyncService.class,
            GitHubDeletionSweepService.class,
            GitHubHeadCheckRunsReread.class,
            GitHubIssueDependencySyncService.class,
            GitHubIssueTypeSyncService.class,
            GitHubSubIssueSyncService.class,
            GitHubTeamSyncService.class
        })
class GitHubFirstSyncIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String INITIAL = "INITIAL";

    @SuppressWarnings("UnusedVariable") // Spring installs the synchronous executor for the test.
    @TestBean(name = "monitoringExecutor")
    private AsyncTaskExecutor monitoringExecutor;

    static AsyncTaskExecutor monitoringExecutor() {
        return new TaskExecutorAdapter(new SyncTaskExecutor());
    }

    @MockitoSpyBean
    private GitHubAppTokenService appTokens;

    @MockitoSpyBean
    private AppInstallations installations;

    @MockitoSpyBean
    private GitHubCalls calls;

    @Autowired
    private GitHubDataSyncService dataSync;

    @Autowired
    private StubInstallationRepositoryListing repositories;

    @Autowired
    private GitHubInstallationEventHandler handler;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private ConnectionCompletion callbacks;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private FailedEventPublications failedPublications;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ActiveConnections sources;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private WebTestClient client;

    @Autowired
    private ProviderEventReceiver receiver;

    @Autowired
    private ProviderEventConsumer consumer;

    @Autowired
    private OrganizationJobs organizations;

    @Autowired
    private GitHubSubjectKeyDeriver deriver;

    @Autowired
    private ObjectMapper mapper;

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
        // Each sync first binds the author of the installation.
        doReturn("first-sync[bot]").when(installations).appLogin();
        ExchangeFilterFunction bot = (request, _) -> {
            assertThat(request.url().getPath()).isEqualTo("/users/first-sync[bot]");
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body("{\"id\":1234}")
                    .build());
        };
        doAnswer(call -> GitHubCallsFixture.over(bot, "synthetic-installation-token")
                        .ofWorkspace(call.<Long>getArgument(0)))
                .when(calls)
                .ofWorkspace(anyLong(), any(ConnectionFencingToken.class), any(ConnectionPurpose.class));
    }

    @AfterEach
    void tearDown() {
        repositories.reset();
    }

    @UnboundEntryPoint
    @Test
    void shouldStoreTheFirstIssueOfANewInstallationOnceAndShowItToItsReaders() throws IOException {
        var issue = delivered("issues.opened");
        var repository = (ObjectNode) issue.path("repository");
        repository.put("private", true).put("visibility", "private");
        long nativeId = repository.path("id").asLong();
        String name = repository.path("name").asString();
        String fullName = repository.path("full_name").asString();
        repositories.returns(List.of(new InstallationRepository(nativeId, fullName, name, true)));
        doReturn(false).when(appTokens).isInstallationSuspended(installationId);
        var installation = delivered("installation.created");
        installation
                .putArray("repositories")
                .addObject()
                .put("id", nativeId)
                .put("name", name)
                .put("full_name", fullName)
                .put("private", true);

        receive("installation", installation, UUID.randomUUID().toString(), 0);
        fixtureSql.first().bind().run(() -> connectedByAPerson(workspace()));
        receive("installation", installation, UUID.randomUUID().toString(), 1);
        handleAll();

        long workspaceId = connected();
        var workspace = fixtureSql
                .first()
                .bind()
                .call(() -> workspaces.findById(workspaceId).orElseThrow());
        long connection = fixtureSql.first().bind().call(() -> WorkspaceTestFixtures.sourceId(workspaceId));
        assertThat(workspace.getStatus()).isEqualTo(WorkspaceStatus.ACTIVE);
        assertThat(fixtureRows.queryForList(
                        "SELECT connection_id FROM github.connected_repository WHERE workspace_id = ? AND native_id = ?",
                        Long.class,
                        workspaceId,
                        nativeId))
                .containsExactly(connection);

        String delivery = UUID.randomUUID().toString();
        receive("issues", issue, delivery, 1);
        handleAll();
        var stored = itemsReadBy(connection, issue);
        assertThat(stored).hasSize(1);

        receive("issues", issue, delivery, 0);
        handleAll();
        assertThat(itemsReadBy(connection, issue)).isEqualTo(stored);

        ProviderUser reader = fixtureSql.first().bind().call(() -> member(workspace, "reader-" + accountId));
        ProviderUser other = fixtureSql.first().bind().call(() -> member(workspace, "other-" + accountId));
        long repositoryId = Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT id FROM github.repository WHERE native_id = ?", Long.class, nativeId));
        WorkspaceTestFixtures.completeListing(
                jdbc,
                repositoryId,
                Duration.ZERO,
                Map.of(Objects.requireNonNull(reader.getId()), GHRepositoryPermission.READ));
        long item = stored.getFirst();
        open(workspace, item, reader)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.item.reference.title")
                .isEqualTo(issue.path("issue").path("title").asString());
        open(workspace, item, other).expectStatus().isNotFound().expectBody(Void.class);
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

    /** The end of the pause has its own sync, because it activates no connection. */
    @Test
    void shouldSyncOnceMoreWhenGitHubReleasesAConnectedWorkspace() throws Exception {
        connectedByAPerson(workspace());
        assertJobs(connected(), INITIAL);
        event("suspend", true);

        event("unsuspend", false);

        assertJobs(connected(), INITIAL, INITIAL);
    }

    /** GitHub sends no event about the repositories while it suspends the installation. */
    @Test
    void shouldMonitorTheRepositoriesOfTheInstallationWhenGitHubReleasesTheWorkspace() throws Exception {
        connectedByAPerson(workspace());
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
        connectedByAPerson(workspace());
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
        connectedByAPerson(workspace());
        long id = connected();
        String slug = workspaces.findById(id).orElseThrow().getWorkspaceSlug();
        fixtureRows.update("""
                INSERT INTO sync_job (workspace_id, connection_id, kind, type, trigger_source, status, created_at, cancel_requested)
                SELECT workspace_id, connection_id, kind, 'BACKFILL', 'MANUAL', 'PENDING', now(), false
                FROM sync_job WHERE workspace_id = ?
                """, id);
        lifecycle.suspendWorkspace(slug);
        lifecycle.resumeWorkspace(slug);
        assertJobs(id, INITIAL, "BACKFILL");

        fixtureRows.update(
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
        connectedByAPerson(workspace());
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
    void shouldRecordTheSuspensionWhenGitHubSuspendsTheInstallationWhileAPersonConnectsIt() {
        doReturn(true).when(appTokens).isAppConfigured();
        Workspace workspace = workspace();
        // No connection can receive the event of GitHub yet, so the connect itself asks.
        doReturn(true).when(appTokens).isInstallationSuspended(installationId);

        connectedByAPerson(workspace);

        await().pollInSameThread()
                .atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(sources.findActive(workspace.getId())
                                .filter(ActiveConnection::paused)
                                .isPresent())
                        .isTrue());
        awaitStatus(workspace, WorkspaceStatus.ACTIVE);
    }

    @Test
    void shouldRecordNoSuspensionWhenItEndsBeforeItsReport() {
        doReturn(true).when(appTokens).isAppConfigured();
        Workspace workspace = workspace();
        doReturn(true, false).when(appTokens).isInstallationSuspended(installationId);

        connectedByAPerson(workspace);

        await().pollInSameThread()
                .atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> verify(appTokens, times(2)).isInstallationSuspended(installationId));
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(sources.findActive(workspace.getId())
                                .filter(ActiveConnection::paused)
                                .isPresent())
                        .isFalse());
    }

    @Test
    void shouldCloseTheWorkspaceWhenGitHubRemovesTheInstallationBeforeTheConnectionCommits() {
        doReturn(true).when(appTokens).isAppConfigured();
        Workspace workspace = workspace();
        doThrow(new InstallationNotFoundException(installationId))
                .when(appTokens)
                .isInstallationSuspended(installationId);

        connectedByAPerson(workspace);

        awaitStatus(workspace, WorkspaceStatus.SUSPENDED);
        assertThat(workspaces.findById(workspace.getId()).orElseThrow().getClosingAt())
                .isNotNull();
    }

    private void awaitStatus(Workspace workspace, WorkspaceStatus status) {
        await().pollInSameThread()
                .atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(workspaces.findById(workspace.getId()))
                        .map(Workspace::getStatus)
                        .contains(status));
    }

    /** A recorded delivery of GitHub, sent by the installation of this test. */
    private ObjectNode delivered(String name) throws IOException {
        var payload = (ObjectNode)
                mapper.readTree(new ClassPathResource("integrations/github/" + name + ".json").getContentAsByteArray());
        ((ObjectNode) payload.path("installation")).put("id", installationId);
        return payload;
    }

    private void receive(String event, ObjectNode payload, String delivery, int added) {
        assertThat(receiver.receive(
                        IntegrationKind.GITHUB,
                        deriver.read(payload, Map.of("X-GitHub-Event", event)),
                        delivery,
                        mapper.writeValueAsBytes(payload)))
                .isEqualTo(new Stored(added));
    }

    private void handleAll() {
        for (int handled = 0; StoredEventHandling.claimOne(consumer, organizations); handled++)
            assertThat(handled).isLessThan(20);
    }

    /** Each item of the stored issue under the import of its repository, once for each connection that reads it. */
    private List<Long> itemsReadBy(long connection, ObjectNode issue) {
        var found = fixtureRows.queryForList(
                """
                SELECT i.id AS item, x.connection_id AS connection
                FROM github.issue stored
                    JOIN github.repository r ON r.id = stored.repository_id
                    JOIN item i ON i.kind='github.issue' AND i.server_id=stored.server_id
                        AND i.native_id=CAST(stored.native_id AS text) AND i.removed_at IS NULL
                    JOIN item_connection x ON x.workspace_id=i.workspace_id AND x.item_id=i.id
                    JOIN item p ON p.workspace_id=i.workspace_id AND p.id=x.parent_item_id AND p.kind='github.repository'
                        AND p.server_id=r.server_id AND p.native_id=CAST(r.native_id AS text)
                WHERE r.native_id = ? AND stored.number = ?
                """,
                issue.path("repository").path("id").asLong(),
                issue.path("issue").path("number").asInt());
        assertThat(found).extracting(row -> row.get("connection")).containsOnly(connection);
        return found.stream()
                .map(row -> (Long) Objects.requireNonNull(row.get("item")))
                .toList();
    }

    private ProviderUser member(Workspace workspace, String name) {
        ProviderUser member = persistUser(name);
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, member);
        ensureMembership(workspace, member, WorkspaceRole.MEMBER);
        return member;
    }

    private WebTestClient.ResponseSpec open(Workspace workspace, long item, ProviderUser member) {
        long account = accountId(member);
        return client.get()
                .uri("/workspaces/{workspaceSlug}/work/items/{item}", workspace.getWorkspaceSlug(), item)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange();
    }

    private void event(String action, boolean suspended) {
        doReturn(suspended).when(appTokens).isInstallationSuspended(installationId);
        handleOn(
                connected(),
                WorkspaceTestFixtures.sourceId(connected()),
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
        return fixtureRows.queryForList(
                "SELECT name_with_owner FROM github.connected_repository WHERE workspace_id = ?",
                String.class,
                connected());
    }

    private long connectedWorkspace;

    private long connected() {
        return connectedWorkspace;
    }

    private void connectedByAPerson(Workspace workspace) {
        connectedWorkspace = workspace.getId();
        var installation = new InstallationData(
                installationId, accountId, login, GitHubAccountType.ORGANIZATION, null, List.of(), null);
        callbacks.completeFirstConnection(
                new ConnectAttempt(workspace.getId(), IntegrationKind.GITHUB, Instant.now(), ownerOf(workspace)),
                new VerifiedInstallation(installation).completed(appTokens.appId()));
    }

    private Workspace workspace() {
        ProviderUser owner = persistUser("owner-" + accountId);
        // Only an active account may connect a tool, so the owner has signed in.
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, owner);
        return createWorkspace(login, login, login, AccountType.ORG, owner);
    }

    private void assertJobs(long workspaceId, String... types) {
        assertThat(fixtureRows.queryForList(
                        "SELECT type FROM sync_job WHERE workspace_id = ? ORDER BY id", String.class, workspaceId))
                .containsExactly(types);
    }
}
