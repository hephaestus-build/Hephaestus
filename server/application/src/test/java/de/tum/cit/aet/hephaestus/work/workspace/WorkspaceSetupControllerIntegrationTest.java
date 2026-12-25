package de.tum.cit.aet.hephaestus.work.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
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
import org.springframework.test.web.reactive.server.WebTestClient;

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
        workspace.getReviewSettings().setReviewScopeRepositories(ReviewScopeMode.SELECTED);
        workspaces.saveAndFlush(workspace);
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
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspace, workspace.getAccountLogin() + "/example", workspace.getId()));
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

        readSetup(workspace)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.open")
                .doesNotHaveJsonPath();
    }

    /** Get started reads both, so neither may refuse a member whom the other answers. */
    @Test
    void shouldAnswerTheSameReadersAsTheOnboardingReadWhenTheyDifferInMembership() {
        var workspace = createWorkspace(
                "setup-readers", "Engineering", "setup-readers", AccountType.ORG, persistUser("owner-setup-readers"));
        var admin = persistUser("setup-readers-admin");
        ensureMembership(workspace, admin, Membership.WorkspaceRole.ADMIN);
        var member = persistUser("setup-readers-member");
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);
        var outsider = persistUser("setup-readers-outsider");

        assertThat(statuses(workspace, "mock-jwt-member-" + accountId(admin))).containsExactly(200, 200);
        assertThat(statuses(workspace, "mock-jwt-member-" + accountId(member))).containsExactly(200, 200);
        assertThat(statuses(workspace, "mock-jwt-member-" + accountId(outsider)))
                .containsExactly(404, 404);
    }

    private List<Integer> statuses(Workspace workspace, String token) {
        return Stream.of("/onboarding/me", "/setup")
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
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspace, workspace.getAccountLogin() + "/example", workspace.getId()));

        readSetup(workspace)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.open")
                .isEqualTo(false);
    }
}
