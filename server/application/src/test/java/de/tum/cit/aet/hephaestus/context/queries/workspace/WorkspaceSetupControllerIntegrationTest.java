package de.tum.cit.aet.hephaestus.context.queries.workspace;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.signin.audit.AuthEventRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewScopeRepository;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewScopeRepositoryRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSettingsFixtures;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;

class WorkspaceSetupControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String READER = "mock-jwt-token-for-test-user";

    @Autowired
    private WebTestClient client;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Autowired
    private ReviewScopeRepositoryRepository reviewTargets;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private ConnectionRepository sourceConnections;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private AuthEventRepository authEvents;

    private SlackMonitoredChannelRepository channels;

    /** Each call of this test binds the workspace that it names. */
    @Autowired
    void repositories(FixtureSql fixtures, SlackMonitoredChannelRepository channels) {
        this.channels = fixtures.asWorkspaceCaller(channels);
    }

    @Autowired
    private ReplaceToken tokens;

    private Connection activate(Connection connection) {
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        var saved = sourceConnections.saveAndFlush(connection);
        ConnectionFixtures.storeToken(
                tokens,
                sourceConnections,
                saved.getWorkspaceId(),
                saved.getKind(),
                "fixture-" + saved.getKind() + saved.getWorkspaceId());
        return saved;
    }

    @Test
    void shouldAcceptAnActiveChannelBeforeTheFirstHistoryRead() {
        var workspace = workspaceWithReaderRole("setup-chat", Membership.WorkspaceRole.ADMIN);
        activate(ConnectionFixtures.slack(workspace.getId(), new SlackConfig("TSETUP", "Setup", null)));
        var channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(workspace.getId());
        channel.setServerId(WorkFixtures.slackServer(workspace.getId()));
        channel.setSlackTeamId("TSETUP");
        channel.setSlackChannelId("CSETUP");
        channels.saveAndFlush(channel);
        readSetup(workspace).expectBody().jsonPath("$.open").isEqualTo(true);
        channel.setConsentState(SlackMonitoredChannel.ConsentState.ACTIVE);
        channel.setIngestAfter(Instant.now());
        channels.saveAndFlush(channel);
        readSetup(workspace).expectBody().jsonPath("$.open").isEqualTo(false);
    }

    private Workspace workspaceWithReaderRole(String slug, Membership.WorkspaceRole role) {
        var workspace = createWorkspace(slug, "Engineering", slug, AccountType.ORG, persistUser("owner-" + slug));
        ensureMembership(workspace, persistUser("testuser"), role);
        return workspace;
    }

    private WebTestClient.ResponseSpec readSetup(Workspace workspace) {
        return client.get()
                .uri("/workspaces/{slug}/setup", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(READER))
                .exchange();
    }

    @Test
    void shouldUseTheBoardPolicyWithoutAConnectionOrCapture() {
        var workspace = workspaceWithReaderRole("setup-board", Membership.WorkspaceRole.ADMIN);
        workspace.getFeatures().setPracticesEnabled(true);
        workspace.getFeatures().setBoardReviewsEnabled(true);
        workspaces.saveAndFlush(workspace);
        readSetup(workspace)
                .expectBody()
                .jsonPath("$.open")
                .isEqualTo(false)
                .jsonPath("$.sources[0].reference.origin.provider")
                .isEqualTo("FIGMA")
                .jsonPath("$.sources[0].firstRead")
                .doesNotHaveJsonPath();
        workspace.getFeatures().setPracticeReviewRequestEnabled(false);
        workspaces.saveAndFlush(workspace);
        readSetup(workspace).expectBody().jsonPath("$.open").isEqualTo(true);
    }

    @Test
    void shouldReportSetupOpenWhenWorkspaceHasNoActiveSourceControl() {
        var workspace = workspaceWithReaderRole("setup-empty", Membership.WorkspaceRole.ADMIN);
        workspace.setAdminPasskeyRequired(true);
        workspaces.saveAndFlush(workspace);

        readSetup(workspace)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.open")
                .isEqualTo(true);
    }

    @Test
    void shouldReportSetupOpenWhenActiveProviderHasNoMonitoredRepository() {
        var workspace = workspaceWithReaderRole("setup-gitlab", Membership.WorkspaceRole.ADMIN);
        connectActivitySource(workspace, ensureGitLabProvider());

        readSetup(workspace)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.open")
                .isEqualTo(true);
    }

    @Test
    void shouldFollowSelectedRepositoryScopeWhenMonitoringAlreadyExists() {
        var workspace = workspaceWithReaderRole("setup-selected", Membership.WorkspaceRole.ADMIN);
        var provider = ensureGitHubProvider();
        connectActivitySource(workspace, provider);
        ReviewSettingsFixtures.select(workspace.getId(), ReviewScopeMode.SELECTED, ReviewScopeMode.ALL);
        var repository = new Repository();
        var now = Instant.now();
        repository.setNativeId(workspace.getId());
        repository.setServerId(Objects.requireNonNull(provider.getId()));
        repository.setName("example");
        repository.setNameWithOwner(workspace.getAccountLogin() + "/example");
        repository.setHtmlUrl(provider.getServerUrl() + "/" + repository.getNameWithOwner());
        repository.setCreatedAt(now);
        repository.setUpdatedAt(now);
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository = repositories.saveAndFlush(repository);
        var monitor = monitors.saveAndFlush(
                connectedRepository(workspace, repository.getNameWithOwner(), repository.getNativeId()));
        long repositoryItemId = StoredWorkFixtures.selectPlace(
                        workspace.getId(), monitor.getConnectionId(), repository.getId())
                .itemId();

        readSetup(workspace)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.open")
                .isEqualTo(true);

        monitor.setIssuesSyncedAt(now);
        monitor.setPullRequestsSyncedAt(now);
        monitors.saveAndFlush(monitor);
        reviewTargets.saveAndFlush(new ReviewScopeRepository(workspace.getId(), repositoryItemId, List.of("main")));

        // A second source with no monitors cannot hide the first source's completed read.
        activate(new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.example.test", 81L, null)));
        readSetup(workspace)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.open")
                .isEqualTo(false);
    }

    @Test
    void shouldReportSetupOpenWhenTheConnectionEndedAndItsRepositoriesRemain() {
        var workspace = workspaceWithReaderRole("setup-disconnected", Membership.WorkspaceRole.ADMIN);
        connectActivitySource(workspace, ensureGitHubProvider());
        var monitor = connectedRepository(workspace, workspace.getAccountLogin() + "/example", workspace.getId());
        monitors.saveAndFlush(monitor);
        readSetup(workspace).expectBody().jsonPath("$.open").isEqualTo(true);
        monitor.setIssuesSyncedAt(Instant.now());
        monitor.setPullRequestsSyncedAt(Instant.now());
        monitors.saveAndFlush(monitor);
        readSetup(workspace)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.open")
                .isEqualTo(false);

        var connection = sourceConnections
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        ConnectionFixtures.end(connectionLifecycle, connection);

        // This transition erases no monitored repository, so only the connection decides here.
        assertThat(sourceConnections.findActive(workspace.getId(), IntegrationKind.GITHUB))
                .isEmpty();
        assertThat(monitors.findByWorkspaceId(workspace.getId())).hasSize(1);
        readSetup(workspace)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.open")
                .isEqualTo(true);
    }

    @Test
    void shouldOmitTheFactWhenReaderIsMember() {
        var workspace = workspaceWithReaderRole("setup-member", Membership.WorkspaceRole.MEMBER);
        connectActivitySource(workspace, ensureGitHubProvider());
        monitors.saveAndFlush(connectedRepository(workspace, "private/hidden", 29L));
        activate(ConnectionFixtures.slack(workspace.getId(), new SlackConfig("THIDDEN", "Hidden team", null)));
        activate(new Connection(
                workspace.getId(),
                IntegrationKind.OUTLINE,
                new OutlineConfig("https://docs.example.test", "hidden-docs")));
        client.get()
                .uri("/workspaces/{slug}/tools", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(READER))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$")
                .isEmpty();

        readSetup(workspace)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.open")
                .doesNotHaveJsonPath()
                .jsonPath("$.sources")
                .doesNotHaveJsonPath();
    }

    /** These reads use the same membership check. */
    @Test
    void shouldAnswerTheSameReadersAsTheOnboardingReadWhenTheyDifferInMembership() {
        var workspace = createWorkspace(
                "setup-readers", "Engineering", "setup-readers", AccountType.ORG, persistUser("owner-setup-readers"));
        var admin = persistUser("setup-readers-admin");
        ensureMembership(workspace, admin, Membership.WorkspaceRole.ADMIN);
        var member = persistUser("setup-readers-member");
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);
        var outsider = persistUser("setup-readers-outsider");

        assertThat(statuses(workspace, "mock-jwt-member-" + accountId(admin))).containsExactly(200, 200, 200);
        assertThat(statuses(workspace, "mock-jwt-member-" + accountId(member))).containsExactly(200, 200, 200);
        assertThat(statuses(workspace, "mock-jwt-member-" + accountId(outsider)))
                .containsExactly(404, 404, 404);
    }

    private List<Integer> statuses(Workspace workspace, String token) {
        return Stream.of("/onboarding/me", "/setup", "/tools")
                .map(path -> client.get()
                        .uri("/workspaces/{slug}" + path, workspace.getWorkspaceSlug())
                        .headers(headers -> headers.setBearerAuth(token))
                        .exchange()
                        .expectBody(Void.class)
                        .returnResult()
                        .getStatus()
                        .value())
                .toList();
    }

    @Test
    void shouldReturnNotFoundAndRecordNoElevationWhenReaderIsAnInstanceAdminWithoutMembership() {
        var workspace = createWorkspace(
                "setup-elevation", "Engineering", "setup-elevation", AccountType.ORG, persistUser("owner-elevation"));
        long instanceAdmin = Objects.requireNonNull(
                persistInstanceAdmin("Setup instance admin").getId());

        client.get()
                .uri("/workspaces/{slug}/setup", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + instanceAdmin))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        assertThat(authEvents.findByAccountSince(instanceAdmin, Instant.EPOCH)).isEmpty();
    }

    @Test
    void shouldReturnNotFoundWhenWorkspaceAdminReadsAnotherWorkspace() {
        workspaceWithReaderRole("setup-admin-owns", Membership.WorkspaceRole.ADMIN);
        var other =
                createWorkspace("setup-other", "Other", "setup-other", AccountType.ORG, persistUser("unrelated-owner"));

        readSetup(other).expectStatus().isNotFound().expectBody(Void.class);
    }

    @Test
    void shouldReportSetupClosedWhenActiveProviderHasARepositoryInScope() {
        var workspace = workspaceWithReaderRole("setup-complete", Membership.WorkspaceRole.OWNER);
        connectActivitySource(workspace, ensureGitHubProvider());
        var monitor = connectedRepository(workspace, workspace.getAccountLogin() + "/example", workspace.getId());
        monitors.saveAndFlush(monitor);
        readSetup(workspace).expectBody().jsonPath("$.open").isEqualTo(true);
        monitor.setIssueRecentCursor("next");
        monitor.setIssueRecentWindowStart(Instant.now());
        monitor.setRecentSyncError("The next run continues.");
        monitors.saveAndFlush(monitor);
        readSetup(workspace).expectBody().jsonPath("$.sources[0].failed").isEqualTo(false);
        monitor.setIssueRecentCursor(null);
        monitor.setIssueRecentWindowStart(null);
        monitor.setRecentSyncError("Sync failed");
        monitors.saveAndFlush(monitor);
        readSetup(workspace).expectBody().jsonPath("$.sources[0].failed").isEqualTo(true);
        monitor.setRecentSyncError(null);
        monitor.setIssuesSyncedAt(Instant.now());
        monitor.setPullRequestsSyncedAt(Instant.now());
        monitors.saveAndFlush(monitor);

        readSetup(workspace)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.open")
                .isEqualTo(false);
    }
}
