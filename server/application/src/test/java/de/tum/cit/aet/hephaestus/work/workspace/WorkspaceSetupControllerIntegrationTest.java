package de.tum.cit.aet.hephaestus.work.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSettingsFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeRepository;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeRepositoryRepository;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
class WorkspaceSetupControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String READER = "mock-jwt-token-for-test-user";

    @Autowired
    private WebTestClient client;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private ReviewScopeRepositoryRepository reviewTargets;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private ItemRepository items;

    @Autowired
    private ConnectionRepository sourceConnections;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private AuthEventRepository authEvents;

    @Autowired
    private OutlineCollectionRepository collections;

    @Autowired
    private SlackMonitoredChannelRepository channels;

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
    void shouldRequireTheFirstCollectionReadAndKeepItAcrossAnotherSourceFailure() {
        var workspace = workspaceWithReaderRole("setup-docs", Membership.WorkspaceRole.ADMIN);
        var other = workspaceWithReaderRole("setup-other-docs", Membership.WorkspaceRole.ADMIN);
        var source = activate(new Connection(
                workspace.getId(),
                IntegrationKind.OUTLINE,
                new OutlineConfig("https://docs.example.test", "docs-team")));
        var collection = new OutlineCollection();
        collection.setWorkspaceId(workspace.getId());
        collection.setConnectionId(source.getId());
        collection.setCollectionId("handbook");
        collections.saveAndFlush(collection);
        readSetup(workspace).expectBody().jsonPath("$.open").isEqualTo(true);
        collection.setDocumentsSyncedAt(Instant.now());
        collection.setSyncStatus(OutlineCollection.SyncStatus.COMPLETE);
        collections.saveAndFlush(collection);
        readSetup(workspace).expectBody().jsonPath("$.open").isEqualTo(false);
        readSetup(other).expectBody().jsonPath("$.open").isEqualTo(true);
        connectActivitySource(workspace, ensureGitHubProvider());
        var failed = sourceConnections
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        ConnectionFixtures.report(failed, ConnectionProblemType.PROVIDER_SUSPENDED, Instant.now());
        sourceConnections.saveAndFlush(failed);
        readSetup(workspace)
                .expectBody()
                .jsonPath("$.open")
                .isEqualTo(false)
                .jsonPath("$.sources[?(@.provider == 'GITHUB')].failed")
                .isEqualTo(List.of(true))
                .jsonPath("$.sources[?(@.provider == 'GITHUB')].ready")
                .isEqualTo(List.of(false))
                .jsonPath("$.sources[?(@.provider == 'OUTLINE')].ready")
                .isEqualTo(List.of(true));
        var refused = sourceConnections
                .findActive(workspace.getId(), IntegrationKind.OUTLINE)
                .orElseThrow();
        ConnectionFixtures.report(refused, ConnectionProblemType.CREDENTIAL_REFUSED, Instant.now());
        sourceConnections.saveAndFlush(refused);
        readSetup(workspace)
                .expectBody()
                .jsonPath("$.open")
                .isEqualTo(true)
                .jsonPath("$.sources[?(@.provider == 'OUTLINE')].firstRead")
                .isEqualTo(List.of(true))
                .jsonPath("$.sources[?(@.provider == 'OUTLINE')].usable")
                .isEqualTo(List.of(false));
    }

    @Test
    void shouldAcceptAnActiveChannelBeforeTheFirstHistoryRead() {
        var workspace = workspaceWithReaderRole("setup-chat", Membership.WorkspaceRole.ADMIN);
        activate(new Connection(workspace.getId(), IntegrationKind.SLACK, new SlackConfig("TSETUP", "Setup", null)));
        var channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(workspace.getId());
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
        workspace.getFeatures().setTeamMentorEnabled(true);
        workspaces.saveAndFlush(workspace);
        readSetup(workspace)
                .expectBody()
                .jsonPath("$.open")
                .isEqualTo(false)
                .jsonPath("$.sources[0].provider")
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
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName("example");
        repository.setNameWithOwner(workspace.getAccountLogin() + "/example");
        repository.setHtmlUrl(provider.getServerUrl() + "/" + repository.getNameWithOwner());
        repository.setPushedAt(now);
        repository.setCreatedAt(now);
        repository.setUpdatedAt(now);
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository = repositories.saveAndFlush(repository);
        var monitor = monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspace, repository.getNameWithOwner(), repository.getNativeId()));
        var item = new Item();
        item.setWorkspaceId(workspace.getId());
        item.setKind(ScmItemEvents.REPOSITORY);
        item.setSourceId(repository.getId());
        item.setCreatedAt(now);
        items.saveAndFlush(item);

        readSetup(workspace)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.open")
                .isEqualTo(true);

        monitor.setIssuesSyncedAt(now);
        monitor.setPullRequestsSyncedAt(now);
        monitors.saveAndFlush(monitor);
        reviewTargets.saveAndFlush(new ReviewScopeRepository(workspace.getId(), monitor.getId(), List.of("main")));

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
        var monitor = WorkspaceTestFixtures.repositoryMonitor(
                workspace, workspace.getAccountLogin() + "/example", workspace.getId());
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
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(workspace, "private/hidden", 29L));
        activate(new Connection(
                workspace.getId(), IntegrationKind.SLACK, new SlackConfig("THIDDEN", "Hidden team", null)));
        activate(new Connection(
                workspace.getId(),
                IntegrationKind.OUTLINE,
                new OutlineConfig("https://docs.example.test", "hidden-docs")));
        client.get()
                .uri("/workspaces/{slug}/work-options", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(READER))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.kinds")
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
        return Stream.of("/onboarding/me", "/setup", "/work-options")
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
        var monitor = WorkspaceTestFixtures.repositoryMonitor(
                workspace, workspace.getAccountLogin() + "/example", workspace.getId());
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
    }
}
