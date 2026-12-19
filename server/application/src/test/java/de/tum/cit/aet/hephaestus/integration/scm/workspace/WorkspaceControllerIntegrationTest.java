package de.tum.cit.aet.hephaestus.integration.scm.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionAudit;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionAuditRepository;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IntegrationAttentionService;
import de.tum.cit.aet.hephaestus.connections.integration.core.events.IntegrationAttentionChangedEvent;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.UserTeamsDTO;
import de.tum.cit.aet.hephaestus.integration.scm.workspace.gitlab.GitLabStoppedProjectDTO;
import de.tum.cit.aet.hephaestus.integration.scm.workspace.gitlab.GitLabStoppedProjectService;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.work.integration.core.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.dto.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.UpdateWorkspaceFeaturesRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.UpdateWorkspaceStatusRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.UpdateWorkspaceTokenRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceListItemDTO;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

class WorkspaceControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @BeforeEach
    void setUpAdminIdentity() {
        persistUser("admin");
    }

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private RepositoryToMonitorRepository repositoryToMonitorRepository;

    @Autowired
    private WorkspaceLifecycleService workspaceLifecycleService;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private ConnectionService connectionService;

    @Autowired
    private ConnectionAuditRepository connectionAuditRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private SyncTargetProvider syncTargetProvider;

    @Autowired
    private WorkspaceRepositoryMonitorService workspaceRepositoryMonitorService;

    @Autowired
    private GitLabStoppedProjectService gitLabStoppedProjectService;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private IntegrationAttentionService attention;

    @Test
    @WithAdminUser
    void createWorkspaceWithInvalidPayloadReturnsValidationProblemDetail() {
        // Omitted, not null: the client leaves out the fields a valid request must carry.
        var request = Map.of("workspaceSlug", "INVALID SLUG", "displayName", "", "accountLogin", "");

        ProblemDetail problem = webTestClient
                .post()
                .uri("/workspaces")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody();

        assertThat(problem).isNotNull();
        assertThat(problem.getTitle()).isEqualTo("Validation failed");
        assertNotNull(problem.getProperties());
        assertThat(problem.getProperties().get("errors"))
                .asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .containsKeys("workspaceSlug", "displayName", "accountLogin", "accountType");
    }

    @Test
    @WithAdminUser
    void shouldRefuseADisplayNameWithADirectionOverrideAndStoreNoWorkspace() {
        var request = new CreateWorkspaceRequestDTO(
                "override-name",
                "Cups\u202E",
                "override-org",
                AccountType.ORG,
                IntegrationKind.GITHUB,
                "ghp_dummy_token_for_test",
                null,
                null,
                null);

        ProblemDetail problem = webTestClient
                .post()
                .uri("/workspaces")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody();

        assertThat(Objects.requireNonNull(problem).getProperties())
                .extractingByKey("errors")
                .asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .containsOnlyKeys("displayName");
        assertThat(workspaceRepository.findByWorkspaceSlug("override-name")).isEmpty();
    }

    @Test
    void createWorkspaceRequiresAuthentication() {
        persistUser("unauthenticated-owner");

        var request = new CreateWorkspaceRequestDTO(
                "unauthenticated",
                "Unauthenticated",
                "unauthenticated",
                AccountType.ORG,
                IntegrationKind.GITLAB,
                null,
                null,
                null,
                null);

        // Anonymous state-changing request: the double-submit CSRF gate (ADR 0017) rejects it 403
        // before authentication runs (no X-XSRF-TOKEN). The mutation is still blocked for anonymous
        // callers; dedicated CSRF + cookie-auth coverage lives in CsrfProtectionIntegrationTest.
        webTestClient
                .post()
                .uri("/workspaces")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);

        assertThat(workspaceRepository.findByWorkspaceSlug("unauthenticated")).isEmpty();
    }

    @Test
    @WithMentorUser
    void anyAuthenticatedUserCanCreateWorkspace() {
        persistUser("mentor");

        var request = new CreateWorkspaceRequestDTO(
                "mentor-space",
                "Mentor Space",
                "mentor-org",
                AccountType.ORG,
                IntegrationKind.GITHUB,
                "ghp_dummy_token_for_test",
                null,
                null,
                null);

        webTestClient
                .post()
                .uri("/workspaces")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);

        assertThat(workspaceRepository.findByWorkspaceSlug("mentor-space")).isPresent();
    }

    @Test
    @WithMentorUser
    void createWorkspaceEndpointAssignsOwnerMembershipAndListsWorkspace() {
        User owner = persistUser("mentor");

        var request = new CreateWorkspaceRequestDTO(
                "controller-space",
                "Controller Space",
                "controller",
                AccountType.ORG,
                IntegrationKind.GITHUB,
                "ghp_dummy_token_for_test",
                null,
                null,
                null);

        WorkspaceDTO created = webTestClient
                .post()
                .uri("/workspaces")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(WorkspaceDTO.class)
                .returnResult()
                .getResponseBody();

        WorkspaceDTO workspace = Objects.requireNonNull(created, "Workspace creation response was null");
        assertThat(workspace.workspaceSlug()).isEqualTo("controller-space");
        assertThat(workspace.status()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        assertThat(workspace.providerType()).isEqualTo(IdentityProviderType.GITHUB);
        assertThat(workspace.serverUrl()).isEqualTo("https://github.com");

        Workspace persistedWorkspace =
                workspaceRepository.findById(workspace.id()).orElseThrow();
        ensureAdminMembership(persistedWorkspace);

        WorkspaceDTO fetched = webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}", workspace.workspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(fetched).isNotNull();
        assertThat(fetched.workspaceSlug()).isEqualTo(workspace.workspaceSlug());

        List<WorkspaceListItemDTO> workspaces = webTestClient
                .get()
                .uri("/workspaces")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(WorkspaceListItemDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(workspaces).isNotNull();
        assertThat(workspaces).extracting(WorkspaceListItemDTO::workspaceSlug).contains(workspace.workspaceSlug());
        assertThat(workspaces).extracting(WorkspaceListItemDTO::providerType).containsOnly(IdentityProviderType.GITHUB);

        var membership = workspaceMembershipRepository
                .findByWorkspace_IdAndId_AccountId(workspace.id(), accountId(owner))
                .orElseThrow(() -> new AssertionError("Owner membership not created"));
        assertThat(membership.getRole()).isEqualTo(Membership.WorkspaceRole.OWNER);
    }

    @Test
    @WithAdminUser
    void listWorkspacesIsSortedByDisplayName() {
        User ownerAlpha = persistUser("sorted-alpha-owner");
        User ownerZulu = persistUser("sorted-zulu-owner");
        User ownerBravo = persistUser("sorted-bravo-owner");

        Workspace workspaceZulu =
                createWorkspace("sorted-zulu", "Zulu Workspace", "sorted-zulu", AccountType.ORG, ownerZulu);
        Workspace workspaceAlpha =
                createWorkspace("sorted-alpha", "Alpha Workspace", "sorted-alpha", AccountType.ORG, ownerAlpha);
        Workspace workspaceBravo =
                createWorkspace("sorted-bravo", "Bravo Workspace", "sorted-bravo", AccountType.ORG, ownerBravo);

        ensureAdminMembership(workspaceZulu);
        ensureAdminMembership(workspaceAlpha);
        ensureAdminMembership(workspaceBravo);

        List<WorkspaceListItemDTO> workspaces = webTestClient
                .get()
                .uri("/workspaces")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(WorkspaceListItemDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(workspaces)
                .isNotNull()
                .filteredOn(workspace ->
                        List.of("sorted-zulu", "sorted-alpha", "sorted-bravo").contains(workspace.workspaceSlug()))
                .extracting(WorkspaceListItemDTO::workspaceSlug)
                .containsExactly("sorted-alpha", "sorted-bravo", "sorted-zulu");
    }

    @Test
    @WithAdminUser
    void repositoryListingAndDeletionAreScopedByWorkspaceSlug() {
        User ownerAlpha = persistUser("alpha-owner");
        User ownerBeta = persistUser("beta-owner");

        Workspace workspaceAlpha = createWorkspace("alpha-space", "Alpha", "alpha", AccountType.ORG, ownerAlpha);
        Workspace workspaceBeta = createWorkspace("beta-space", "Beta", "beta", AccountType.ORG, ownerBeta);

        ensureAdminMembership(workspaceAlpha);
        ensureAdminMembership(workspaceBeta);

        RepositoryToMonitor repository = new RepositoryToMonitor();
        repository.setNativeId(12345L);
        repository.setNameWithOwner("acme/demo-repo");
        repository.setWorkspace(workspaceAlpha);
        repository = repositoryToMonitorRepository.save(repository);
        workspaceAlpha.getRepositoriesToMonitor().add(repository);
        workspaceRepository.save(workspaceAlpha);

        String[] alphaRepositories = webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/repositories", workspaceAlpha.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String[].class)
                .returnResult()
                .getResponseBody();
        assertThat(alphaRepositories).isNotNull();
        assertThat(alphaRepositories).containsExactly("acme/demo-repo");

        String[] betaRepositories = webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/repositories", workspaceBeta.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String[].class)
                .returnResult()
                .getResponseBody();
        assertThat(betaRepositories).isNotNull();
        assertThat(betaRepositories).isEmpty();

        webTestClient
                .delete()
                .uri(
                        "/workspaces/{workspaceSlug}/repositories?nameWithOwner={nameWithOwner}",
                        workspaceBeta.getWorkspaceSlug(),
                        "acme/demo-repo")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        webTestClient
                .delete()
                .uri(
                        "/workspaces/{workspaceSlug}/repositories?nameWithOwner={nameWithOwner}",
                        workspaceAlpha.getWorkspaceSlug(),
                        "acme/demo-repo")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(repositoryToMonitorRepository.findById(repository.getId())).isEmpty();

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspaceAlpha.getId()))
                .isEmpty();
    }

    @Test
    @WithAdminUser
    void updateTokenOnAGitHubAppConnectionReturnsConnectionModeConflictProblemDetail() {
        User owner = persistUser("app-token-owner");
        Workspace workspace = createWorkspace("app-token-space", "App Token", "app-token", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        seedGitHubAppConnection(workspace);

        ProblemDetail problem = webTestClient
                .patch()
                .uri("/workspaces/{workspaceSlug}/token", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceTokenRequestDTO("ghp_replacement_token_for_test"))
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody();

        assertThat(problem).isNotNull();
        assertThat(problem.getTitle()).isEqualTo("Connection mode conflict");
        assertThat(problem.getDetail()).contains("App installation");
    }

    private void seedGitHubAppConnection(Workspace workspace) {
        Connection connection = new Connection(
                workspace,
                IntegrationKind.GITHUB,
                "100",
                new ConnectionConfig.GitHubAppConfig(100L, "app-token", null, Set.of()));
        connection.setDisplayName("app-token");
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        connectionRepository.save(connection);
    }

    @Test
    @WithAdminUser
    void unknownWorkspaceReturnsProblemDetail() {
        ProblemDetail problem = webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}", "missing-space")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody();

        assertThat(problem).isNotNull();
        assertThat(problem.getTitle()).isEqualTo("Resource not found");
        assertThat(problem.getDetail()).contains("missing-space");
    }

    @Test
    @WithAdminUser
    void duplicateWorkspaceSlugReturnsConflictProblemDetail() {
        User owner = persistUser("duplicate-owner");
        createWorkspace("duplicate-space", "Duplicate", "duplicate", AccountType.ORG, owner);

        var request = new CreateWorkspaceRequestDTO(
                "duplicate-space",
                "Duplicate",
                "duplicate",
                AccountType.ORG,
                IntegrationKind.GITHUB,
                "ghp_dummy_token_for_test",
                null,
                null,
                null);

        ProblemDetail problem = webTestClient
                .post()
                .uri("/workspaces")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody();

        assertThat(problem).isNotNull();
        assertThat(problem.getTitle()).isEqualTo("Workspace slug conflict");
        assertThat(problem.getDetail()).contains("duplicate-space");

        assertThat(workspaceRepository.findByWorkspaceSlug("duplicate-space")).isPresent();
    }

    @Test
    @WithAdminUser
    void workspaceUsersEndpointIsScopedToRequestedWorkspace() {
        User ownerAlpha = persistUser("alpha-users-owner");
        User ownerBeta = persistUser("beta-users-owner");
        User contributor = persistUser("workspace-contributor");

        Workspace workspaceAlpha =
                createWorkspace("alpha-users", "Alpha Users", "alpha-users", AccountType.ORG, ownerAlpha);
        Workspace workspaceBeta = createWorkspace("beta-users", "Beta Users", "beta-users", AccountType.ORG, ownerBeta);

        ensureAdminMembership(workspaceAlpha);
        ensureAdminMembership(workspaceBeta);

        workspaceMembershipService.createMembership(
                workspaceAlpha, accountId(contributor), Membership.WorkspaceRole.MEMBER);

        List<UserTeamsDTO> alphaUsers = webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/users", workspaceAlpha.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(UserTeamsDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(alphaUsers).isNotNull();
        List<String> alphaLogins = alphaUsers.stream()
                .map(UserTeamsDTO::login)
                .filter(login -> !"admin".equals(login))
                .toList();
        assertThat(alphaLogins).containsExactlyInAnyOrder(ownerAlpha.getLogin(), contributor.getLogin());

        List<UserTeamsDTO> betaUsers = webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/users", workspaceBeta.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(UserTeamsDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(betaUsers).isNotNull();
        List<String> betaLogins = betaUsers.stream()
                .map(UserTeamsDTO::login)
                .filter(login -> !"admin".equals(login))
                .toList();
        assertThat(betaLogins).containsExactly(ownerBeta.getLogin());
    }

    @Test
    @WithAdminUser
    void repositoryAlreadyMonitoredReturnsProblemDetail() {
        User owner = persistUser("repo-conflict-owner");
        Workspace workspace =
                createWorkspace("repo-conflict", "Repo Conflict", "repo-conflict", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        connectionService.provisionPatConnection(
                workspace,
                IntegrationKind.GITHUB,
                "pat",
                new ConnectionConfig.GitHubPatConfig("repo-conflict", null, Set.of()),
                "ghp_dummy_token_for_test",
                "repo-conflict-" + workspace.getId());

        RepositoryToMonitor repository = new RepositoryToMonitor();
        repository.setNativeId(12345L);
        repository.setNameWithOwner("acme/test-repo");
        repository.setWorkspace(workspace);
        repository = repositoryToMonitorRepository.save(repository);
        workspace.getRepositoriesToMonitor().add(repository);
        workspaceRepository.save(workspace);

        ProblemDetail problem = webTestClient
                .post()
                .uri(
                        "/workspaces/{workspaceSlug}/repositories?nameWithOwner={nameWithOwner}",
                        workspace.getWorkspaceSlug(),
                        "acme/test-repo")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody();

        assertThat(problem).isNotNull();
        assertThat(problem.getTitle()).isEqualTo("Repository already monitored");
        assertThat(problem.getDetail()).contains("acme/test-repo");
    }

    @Test
    @WithAdminUser
    void shouldReadAllProjectsWhenAnActiveGitLabWorkspaceFollowsItsWholeGroup() {
        Workspace workspace = seedActiveGitLabWorkspace("selection-read", 7101L);

        webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/repositories/selection", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.repositorySelection")
                .isEqualTo("ALL");
    }

    @Test
    @WithAdminUser
    void shouldKeepCurrentMonitorsWhenAnOwnerSwitchesAGitLabWorkspaceToSelectedProjects() {
        Workspace workspace = seedActiveGitLabWorkspace("selection-narrow", 7201L);
        RepositoryToMonitor monitor = repositoryToMonitorRepository
                .findByWorkspaceIdAndNameWithOwner(workspace.getId(), "selection-narrow/kept-project")
                .orElseThrow();

        webTestClient
                .patch()
                .uri("/workspaces/{workspaceSlug}/repositories/selection", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("repositorySelection", "SELECTED"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.repositorySelection")
                .isEqualTo("SELECTED");

        webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/repositories/selection", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.repositorySelection")
                .isEqualTo("SELECTED");

        Workspace narrowed = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(narrowed.getRepositorySelection()).isEqualTo(RepositorySelection.SELECTED);

        RepositoryToMonitor kept =
                repositoryToMonitorRepository.findById(monitor.getId()).orElseThrow();
        assertThat(kept.getNameWithOwner()).isEqualTo("selection-narrow/kept-project");
        assertThat(kept.getNativeId()).isEqualTo(7201L);

        String[] monitored = webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/repositories", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String[].class)
                .returnResult()
                .getResponseBody();
        assertThat(monitored).containsExactly("selection-narrow/kept-project");
    }

    @Test
    @WithAdminUser
    void shouldRecordEachRealChangeWithItsActorWhenAnOwnerNarrowsRepeatsAndWidens() {
        Workspace workspace = seedActiveGitLabWorkspace("selection-audit", 7301L);
        long actor =
                Objects.requireNonNull(ensureOwnerMembership(workspace).getId().getAccountId());

        for (String selection : List.of("SELECTED", "SELECTED", "ALL")) {
            webTestClient
                    .patch()
                    .uri("/workspaces/{workspaceSlug}/repositories/selection", workspace.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of("repositorySelection", selection))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.repositorySelection")
                    .isEqualTo(selection);
        }

        webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/repositories/selection", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.repositorySelection")
                .isEqualTo("ALL");
        assertThat(workspaceRepository.findById(workspace.getId()).orElseThrow().getRepositorySelection())
                .isEqualTo(RepositorySelection.ALL);
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndNameWithOwner(
                        workspace.getId(), "selection-audit/kept-project"))
                .hasValueSatisfying(monitor -> assertThat(monitor.getNativeId()).isEqualTo(7301L));
        // The repeated narrowing changed nothing, so it recorded nothing.
        AuditedRequestCheck.acceptUnchanged(ScmWorkspaceController.class, "updateGitLabRepositorySelection");
        assertThat(selectionChanges(workspace))
                .extracting(ConnectionAudit::getDetail, ConnectionAudit::getActorAccountId)
                .containsExactlyInAnyOrder(tuple("ALL → SELECTED", actor), tuple("SELECTED → ALL", actor));
    }

    @ParameterizedTest
    @EnumSource(names = {"GITHUB", "GITLAB"})
    @WithMentorUser
    void shouldAnswerAMemberWithoutTheSetupOfTheConnections(IdentityProviderType source) {
        User mentor = persistUser("mentor");
        Workspace joined = createWorkspace(
                "answer-member", "Answer member", "answer-member", AccountType.ORG, persistUser("answer-member-owner"));
        ensureMembership(joined, mentor, Membership.WorkspaceRole.MEMBER);
        connectActivitySource(
                joined, source == IdentityProviderType.GITHUB ? ensureGitHubProvider() : ensureGitLabProvider());
        Connection slack = new Connection(
                joined,
                IntegrationKind.SLACK,
                "T-answer",
                new ConnectionConfig.SlackConfig("T-answer", "Engineering", null, Set.of()));
        ConnectionFixtures.reachState(slack, IntegrationState.ACTIVE);
        connectionRepository.save(slack);

        Map<String, Object> answer = webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}", joined.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody();

        // A new property is a fact that every member may read: an admin's fact belongs in the integrations catalog.
        assertThat(answer)
                .containsOnlyKeys(
                        "id",
                        "workspaceSlug",
                        "workspaceAddress",
                        "displayName",
                        "publicActivityEnabled",
                        "status",
                        "accountLogin",
                        "kind",
                        "providerType",
                        "serverUrl",
                        "createdAt",
                        "updatedAt",
                        "practicesEnabled",
                        "practiceReviewEventEnabled",
                        "practiceReviewRequestEnabled",
                        "teamMentorEnabled");
    }

    @Test
    @WithMentorUser
    void shouldLetOnlyAWorkspaceAdminReadOrChangeTheProjectSelection() {
        User mentor = persistUser("mentor");
        Workspace foreign = seedActiveGitLabWorkspace("selection-foreign", 7401L);
        Workspace joined = seedActiveGitLabWorkspace("selection-member", 7402L);
        ensureMembership(joined, mentor, Membership.WorkspaceRole.MEMBER);
        Workspace administered = seedActiveGitLabWorkspace("selection-administered", 7403L);
        ensureMembership(administered, mentor, Membership.WorkspaceRole.ADMIN);

        // A non-member cannot tell the workspace exists; a member without the role is refused.
        for (Map.Entry<Workspace, HttpStatus> refusal : Map.of(
                        foreign, HttpStatus.NOT_FOUND, joined, HttpStatus.FORBIDDEN)
                .entrySet()) {
            Workspace refused = refusal.getKey();
            HttpStatus expected = refusal.getValue();
            webTestClient
                    .get()
                    .uri("/workspaces/{workspaceSlug}/repositories/selection", refused.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isEqualTo(expected)
                    .expectBody(Void.class);
            webTestClient
                    .patch()
                    .uri("/workspaces/{workspaceSlug}/repositories/selection", refused.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of("repositorySelection", "SELECTED"))
                    .exchange()
                    .expectStatus()
                    .isEqualTo(expected)
                    .expectBody(Void.class);
            assertThat(workspaceRepository
                            .findById(refused.getId())
                            .orElseThrow()
                            .getRepositorySelection())
                    .isEqualTo(RepositorySelection.ALL);
            assertThat(selectionChanges(refused)).isEmpty();
        }

        webTestClient
                .patch()
                .uri("/workspaces/{workspaceSlug}/repositories/selection", administered.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("repositorySelection", "SELECTED"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.repositorySelection")
                .isEqualTo("SELECTED");
        assertThat(workspaceRepository
                        .findById(administered.getId())
                        .orElseThrow()
                        .getRepositorySelection())
                .isEqualTo(RepositorySelection.SELECTED);
        assertThat(selectionChanges(administered))
                .extracting(ConnectionAudit::getActorAccountId)
                .containsExactly(accountId(mentor));
    }

    @Test
    @WithAdminUser
    void shouldRefuseTheProjectSelectionWhenTheWorkspaceHasNoActiveGitLabConnection() {
        User gitHubOwner = persistUser("selection-github-owner");
        Workspace gitHub = createWorkspace(
                "selection-github", "Selection GitHub", "selection-github", AccountType.ORG, gitHubOwner);
        ensureOwnerMembership(gitHub);
        seedGitHubAppConnection(gitHub);
        Workspace paused = seedActiveGitLabWorkspace("selection-paused", 7601L);
        connectionService.transition(
                connectionRepository
                        .findActive(paused.getId(), IntegrationKind.GITLAB)
                        .orElseThrow(),
                new ConnectionService.TransitionRequest(
                        IntegrationState.SUSPENDED,
                        "TEST_SUSPENDED",
                        "SYSTEM",
                        "selection-test",
                        UUID.randomUUID().toString(),
                        "Paused"));

        for (Workspace refused : List.of(gitHub, paused)) {
            webTestClient
                    .get()
                    .uri("/workspaces/{workspaceSlug}/repositories/selection", refused.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isEqualTo(HttpStatus.CONFLICT)
                    .expectBody(Void.class);
            ProblemDetail problem = webTestClient
                    .patch()
                    .uri("/workspaces/{workspaceSlug}/repositories/selection", refused.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of("repositorySelection", "SELECTED"))
                    .exchange()
                    .expectStatus()
                    .isEqualTo(HttpStatus.CONFLICT)
                    .expectHeader()
                    .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                    .expectBody(ProblemDetail.class)
                    .returnResult()
                    .getResponseBody();

            assertThat(problem).isNotNull();
            assertThat(problem.getDetail()).contains("no active GitLab connection");
            assertThat(workspaceRepository
                            .findById(refused.getId())
                            .orElseThrow()
                            .getRepositorySelection())
                    .isNotEqualTo(RepositorySelection.SELECTED);
        }
    }

    @Test
    @WithAdminUser
    void shouldRejectAProjectSelectionRequestWithoutAKnownSelection() {
        Workspace workspace = seedActiveGitLabWorkspace("selection-invalid", 7501L);

        for (String body : List.of("{}", "{\"repositorySelection\":null}", "{\"repositorySelection\":\"SOME\"}")) {
            webTestClient
                    .patch()
                    .uri("/workspaces/{workspaceSlug}/repositories/selection", workspace.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(body)
                    .exchange()
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(Void.class);
        }

        assertThat(workspaceRepository.findById(workspace.getId()).orElseThrow().getRepositorySelection())
                .isEqualTo(RepositorySelection.ALL);
        assertThat(selectionChanges(workspace)).isEmpty();
    }

    @Test
    @WithMentorUser
    void shouldAllowListingAndRemovalOnlyWhenTheCallerAdministersTheProjectsWorkspace() {
        User mentor = persistUser("mentor");
        Workspace joined = seedActiveGitLabWorkspace("stopped-member", 7701L);
        ensureMembership(joined, mentor, Membership.WorkspaceRole.MEMBER);
        Workspace administered = seedActiveGitLabWorkspace("stopped-administered", 7702L);
        ensureMembership(administered, mentor, Membership.WorkspaceRole.ADMIN);
        long joinedRoot = stopKeptProject(joined, 7701L);
        long administeredRoot = stopKeptProject(administered, 7702L);
        String workspaceRef = administered.getId().toString();
        assertThat(jdbc.queryForList(
                        "SELECT entry_id FROM privacy_journal WHERE kind='REPOSITORY_REMOVED' AND refs->>'workspaceId'=?",
                        UUID.class,
                        workspaceRef))
                .isEmpty();
        Long repositoryId = jdbc.queryForObject("SELECT source_id FROM item WHERE id=?", Long.class, administeredRoot);
        UUID joinedReceipt = gitLabStoppedProjectService
                .getStoppedProjects(joined.getId())
                .getFirst()
                .stopReceipt();

        webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/repositories/stopped", joined.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        webTestClient
                .delete()
                .uri(
                        "/workspaces/{workspaceSlug}/repositories/stopped/{repositoryItemId}?stopReceipt={stopReceipt}",
                        joined.getWorkspaceSlug(),
                        joinedRoot,
                        joinedReceipt)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        // The administered workspace cannot reach the other workspace's kept project by its ID.
        webTestClient
                .delete()
                .uri(
                        "/workspaces/{workspaceSlug}/repositories/stopped/{repositoryItemId}?stopReceipt={stopReceipt}",
                        administered.getWorkspaceSlug(),
                        joinedRoot,
                        joinedReceipt)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(kept(joined, joinedRoot)).isTrue();

        List<GitLabStoppedProjectDTO> listed = webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/repositories/stopped", administered.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(GitLabStoppedProjectDTO.class)
                .returnResult()
                .getResponseBody();
        assertNotNull(listed);
        assertThat(listed).singleElement().satisfies(project -> {
            assertThat(project.repositoryItemId()).isEqualTo(String.valueOf(administeredRoot));
            assertThat(project.nameWithOwner()).isEqualTo("stopped-administered/kept-project");
        });
        webTestClient
                .delete()
                .uri(
                        "/workspaces/{workspaceSlug}/repositories/stopped/{repositoryItemId}?stopReceipt={stopReceipt}",
                        administered.getWorkspaceSlug(),
                        administeredRoot,
                        listed.getFirst().stopReceipt())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(kept(administered, administeredRoot)).isFalse();
        assertThat(jdbc.queryForList(
                        "SELECT refs->>'repositoryId' FROM privacy_journal WHERE kind='REPOSITORY_REMOVED'"
                                + " AND refs->>'workspaceId'=? AND entry_id=?",
                        String.class,
                        workspaceRef,
                        listed.getFirst().stopReceipt()))
                .containsExactly(Objects.requireNonNull(repositoryId).toString());
        assertThat(kept(joined, joinedRoot)).isTrue();
        assertThat(stoppedProjectRemovals(administered))
                .extracting(ConnectionAudit::getDetail, ConnectionAudit::getActorAccountId)
                .containsExactly(tuple("stopped-administered/kept-project", accountId(mentor)));
    }

    @Test
    @WithAdminUser
    void shouldRefuseToRemoveKeptProjectWorkWhenTheGitLabConnectionIsPaused() {
        Workspace workspace = seedActiveGitLabWorkspace("stopped-paused", 7801L);
        long root = stopKeptProject(workspace, 7801L);
        long repositoryId = Objects.requireNonNull(itemRepository
                .findByIdAndWorkspaceId(root, workspace.getId())
                .orElseThrow()
                .getSourceId());
        Connection active = connectionRepository
                .findActive(workspace.getId(), IntegrationKind.GITLAB)
                .orElseThrow();
        Connection paused = connectionService.transition(
                active,
                new ConnectionService.TransitionRequest(
                        IntegrationState.SUSPENDED,
                        "TEST_SUSPENDED",
                        "SYSTEM",
                        "stopped-project-test",
                        UUID.randomUUID().toString(),
                        "Paused"));
        UUID receipt = listedReceipt(workspace, root);

        ProblemDetail problem = webTestClient
                .delete()
                .uri(
                        "/workspaces/{workspaceSlug}/repositories/stopped/{repositoryItemId}?stopReceipt={stopReceipt}",
                        workspace.getWorkspaceSlug(),
                        root,
                        receipt)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody();

        assertThat(problem).isNotNull();
        assertThat(problem.getDetail()).contains("Resume the GitLab connection");
        assertThat(kept(workspace, root)).isTrue();
        assertThat(repositoryRepository.findById(repositoryId)).isPresent();
        assertThat(listedReceipt(workspace, root)).isEqualTo(receipt);
        assertThat(stoppedProjectRemovals(workspace)).isEmpty();

        connectionService.transition(
                paused,
                new ConnectionService.TransitionRequest(
                        IntegrationState.ACTIVE,
                        "TEST_RESUMED",
                        "SYSTEM",
                        "stopped-project-test",
                        UUID.randomUUID().toString(),
                        "Resumed"));
        webTestClient
                .delete()
                .uri(
                        "/workspaces/{workspaceSlug}/repositories/stopped/{repositoryItemId}?stopReceipt={stopReceipt}",
                        workspace.getWorkspaceSlug(),
                        root,
                        receipt)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(kept(workspace, root)).isFalse();
        assertThat(repositoryRepository.findById(repositoryId)).isEmpty();
        assertThat(stoppedProjectRemovals(workspace)).hasSize(1);
    }

    @Test
    @WithAdminUser
    void shouldReturnAConflictAndKeepStoppedWorkWhenAnotherTransactionClaimsItsSource() throws Exception {
        Workspace workspace = seedActiveGitLabWorkspace("stopped-conflict", 7901L);
        long root = stopKeptProject(workspace, 7901L);
        long repositoryId = Objects.requireNonNull(itemRepository
                .findByIdAndWorkspaceId(root, workspace.getId())
                .orElseThrow()
                .getSourceId());
        UUID receipt = listedReceipt(workspace, root);
        var claimed = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            var claim = executor.submit(() -> transactions.executeWithoutResult(status -> {
                assertThat(repositoryRepository.acquireIndexClaim(repositoryId)).contains(repositoryId);
                claimed.countDown();
                try {
                    assertThat(release.await(20, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
            }));
            assertThat(claimed.await(20, TimeUnit.SECONDS)).isTrue();

            ProblemDetail problem = webTestClient
                    .delete()
                    .uri(
                            "/workspaces/{workspaceSlug}/repositories/stopped/{repositoryItemId}?stopReceipt={stopReceipt}",
                            workspace.getWorkspaceSlug(),
                            root,
                            receipt)
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isEqualTo(HttpStatus.CONFLICT)
                    .expectBody(ProblemDetail.class)
                    .returnResult()
                    .getResponseBody();

            assertThat(problem).isNotNull();
            assertThat(problem.getTitle()).isEqualTo("Concurrent change");
            assertThat(problem.getDetail()).isEqualTo("Another request is changing this data. Reload and try again.");
            assertThat(kept(workspace, root)).isTrue();
            assertThat(listedReceipt(workspace, root)).isEqualTo(receipt);
            assertThat(repositoryRepository.findById(repositoryId)).isPresent();
            assertThat(stoppedProjectRemovals(workspace)).isEmpty();
            release.countDown();
            claim.get(20, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(20, TimeUnit.SECONDS)).isTrue();
        }

        webTestClient
                .delete()
                .uri(
                        "/workspaces/{workspaceSlug}/repositories/stopped/{repositoryItemId}?stopReceipt={stopReceipt}",
                        workspace.getWorkspaceSlug(),
                        root,
                        receipt)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        assertThat(kept(workspace, root)).isFalse();
        assertThat(stoppedProjectRemovals(workspace)).hasSize(1);
    }

    /** Indexes the seeded project through its monitor, then stops it, so the workspace keeps its repository item. */
    private long stopKeptProject(Workspace workspace, long nativeId) {
        String name = workspace.getWorkspaceSlug() + "/kept-project";
        Repository repository = new Repository();
        repository.setNativeId(nativeId);
        repository.setProvider(ensureGitLabProvider());
        repository.setName("kept-project");
        repository.setNameWithOwner(name);
        repository.setHtmlUrl("https://gitlab.com/" + name);
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository = repositoryRepository.saveAndFlush(repository);
        RepositoryToMonitor monitor = repositoryToMonitorRepository
                .findByWorkspaceIdAndNameWithOwner(workspace.getId(), name)
                .orElseThrow();
        syncTargetProvider.reconcileSyncTargetIdentity(monitor.getId(), nativeId, name);
        long root = itemRepository
                .findSource(workspace.getId(), "scm.repository", Objects.requireNonNull(repository.getId()))
                .orElseThrow()
                .getId();
        workspaceRepositoryMonitorService.removeRepositoryFromMonitor(workspace.getWorkspaceSlug(), name);
        return root;
    }

    private boolean kept(Workspace workspace, long root) {
        return itemRepository
                        .findByIdAndWorkspaceId(root, workspace.getId())
                        .orElseThrow()
                        .getRemovedAt()
                == null;
    }

    private UUID listedReceipt(Workspace workspace, long root) {
        return gitLabStoppedProjectService.getStoppedProjects(workspace.getId()).stream()
                .filter(project -> project.repositoryItemId().equals(String.valueOf(root)))
                .findFirst()
                .orElseThrow()
                .stopReceipt();
    }

    private List<ConnectionAudit> stoppedProjectRemovals(Workspace workspace) {
        return connectionRepository
                .findFirstByWorkspaceIdAndKindAndStateOrderByCreatedAtDesc(
                        workspace.getId(), IntegrationKind.GITLAB, IntegrationState.ACTIVE)
                .or(() -> connectionRepository.findFirstByWorkspaceIdAndKindAndStateOrderByCreatedAtDesc(
                        workspace.getId(), IntegrationKind.GITLAB, IntegrationState.SUSPENDED))
                .map(
                        connection -> connectionAuditRepository
                                .findByWorkspaceIdAndConnectionIdOrderByOccurredAtDesc(
                                        workspace.getId(), connection.getId())
                                .stream()
                                .filter(audit -> audit.getEventType().equals("STOPPED_PROJECT_WORK_REMOVED"))
                                .toList())
                .orElseThrow();
    }

    private List<ConnectionAudit> selectionChanges(Workspace workspace) {
        Long connectionId = connectionRepository
                .findFirstByWorkspaceIdAndKindAndStateOrderByCreatedAtDesc(
                        workspace.getId(), IntegrationKind.GITLAB, IntegrationState.ACTIVE)
                .orElseThrow()
                .getId();
        return connectionAuditRepository
                .findByWorkspaceIdAndConnectionIdOrderByOccurredAtDesc(workspace.getId(), connectionId)
                .stream()
                .filter(audit -> audit.getEventType().equals("PROJECT_SELECTION_CHANGED"))
                .toList();
    }

    // GitLab creation follows every project of the group unless the creator selects projects.
    private Workspace seedActiveGitLabWorkspace(String slug, long projectNativeId) {
        User owner = persistUser(slug + "-owner");
        Workspace workspace = createWorkspace(slug, "Selection " + slug, slug, AccountType.ORG, owner);
        ensureOwnerMembership(workspace);
        workspace.setRepositorySelection(RepositorySelection.ALL);

        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setNameWithOwner(slug + "/kept-project");
        monitor.setNativeId(projectNativeId);
        monitor.setWorkspace(workspace);
        monitor = repositoryToMonitorRepository.save(monitor);
        workspace.getRepositoriesToMonitor().add(monitor);
        workspaceRepository.save(workspace);

        connectActivitySource(workspace, ensureGitLabProvider());
        return workspace;
    }

    @Test
    @WithAdminUser
    void patchingStatusOnPurgedWorkspaceReturnsConflictProblemDetail() {
        User owner = persistUser("purged-owner");
        Workspace workspace = createWorkspace("purged-space", "Purged", "purged", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        workspaceLifecycleService.purgeWorkspace(workspace.getWorkspaceSlug());

        ProblemDetail problem = webTestClient
                .patch()
                .uri("/workspaces/{workspaceSlug}/status", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceStatusRequestDTO(Workspace.WorkspaceStatus.ACTIVE))
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody();

        assertThat(problem).isNotNull();
        assertThat(problem.getTitle()).isEqualTo("Workspace lifecycle violation");
        assertThat(problem.getDetail()).contains("purged");
    }

    @Test
    @WithAdminUser
    void patchingStatusToPurgedReturnsConflictAndLeavesWorkspaceActive() {
        User owner = persistUser("purge-bypass-owner");
        Workspace workspace = createWorkspace("purge-bypass", "Purge Bypass", "purge-bypass", AccountType.ORG, owner);
        ensureAdminMembership(workspace);

        ProblemDetail problem = webTestClient
                .patch()
                .uri("/workspaces/{workspaceSlug}/status", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceStatusRequestDTO(Workspace.WorkspaceStatus.PURGED))
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody();

        assertThat(problem).isNotNull();
        assertThat(problem.getTitle()).isEqualTo("Workspace lifecycle violation");
        assertThat(problem.getDetail()).contains("DELETE").contains("OWNER");

        Workspace unchanged = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(unchanged.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    @Test
    @WithAdminUser
    void updateStatusEndpointTransitionsWorkspaceLifecycle() {
        User owner = persistUser("status-owner");
        Workspace workspace = createWorkspace("status-space", "Status", "status", AccountType.ORG, owner);
        ensureAdminMembership(workspace);

        WorkspaceDTO suspended = webTestClient
                .patch()
                .uri("/workspaces/{workspaceSlug}/status", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceStatusRequestDTO(Workspace.WorkspaceStatus.SUSPENDED))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(suspended).isNotNull();
        assertThat(suspended.status()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);

        Workspace suspendedEntity =
                workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(suspendedEntity.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);

        WorkspaceDTO resumed = webTestClient
                .patch()
                .uri("/workspaces/{workspaceSlug}/status", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceStatusRequestDTO(Workspace.WorkspaceStatus.ACTIVE))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(resumed).isNotNull();
        assertThat(resumed.status()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);

        Workspace resumedEntity =
                workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(resumedEntity.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    @Test
    @WithAdminUser
    void suspendedWorkspaceIsHiddenFromScopedRoutesButAllowsStatusUpdates() {
        User owner = persistUser("suspended-owner");
        Workspace workspace = createWorkspace("suspended-space", "Suspended", "suspended", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        workspaceLifecycleService.suspendWorkspace(workspace.getWorkspaceSlug());

        ProblemDetail hidden = webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/repositories", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody();

        assertThat(hidden).isNotNull();
        assertThat(hidden.getTitle()).isEqualTo("Resource not found");

        WorkspaceDTO suspended = webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(suspended).isNotNull();
        assertThat(suspended.status()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);

        WorkspaceDTO resumed = webTestClient
                .patch()
                .uri("/workspaces/{workspaceSlug}/status", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceStatusRequestDTO(Workspace.WorkspaceStatus.ACTIVE))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(resumed).isNotNull();
        assertThat(resumed.status()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);

        Workspace resumedEntity =
                workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(resumedEntity.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    @Test
    @WithMentorUser
    void shouldListASuspendedWorkspaceOnlyForTheAdminsAndOwnersWhoCanResumeIt() {
        User mentor = persistUser("mentor");
        User owner = persistUser("listing-owner");
        Workspace joined = createWorkspace("listing-member", "Listing member", "listing-m", AccountType.ORG, owner);
        ensureMembership(joined, mentor, Membership.WorkspaceRole.MEMBER);
        Workspace administered = createWorkspace("listing-admin", "Listing admin", "listing-a", AccountType.ORG, owner);
        ensureMembership(administered, mentor, Membership.WorkspaceRole.ADMIN);
        Workspace owned = createWorkspace("listing-owned", "Listing owned", "listing-o", AccountType.ORG, owner);
        ensureMembership(owned, mentor, Membership.WorkspaceRole.OWNER);
        Workspace active = createWorkspace("listing-active", "Listing active", "listing-x", AccountType.ORG, owner);
        ensureMembership(active, mentor, Membership.WorkspaceRole.MEMBER);
        for (Workspace workspace : List.of(joined, administered, owned)) {
            workspaceLifecycleService.suspendWorkspace(workspace.getWorkspaceSlug());
        }

        List<WorkspaceListItemDTO> listed = webTestClient
                .get()
                .uri("/workspaces")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(WorkspaceListItemDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(listed)
                .extracting(WorkspaceListItemDTO::workspaceSlug, WorkspaceListItemDTO::status)
                .contains(
                        tuple("listing-admin", Workspace.WorkspaceStatus.SUSPENDED),
                        tuple("listing-owned", Workspace.WorkspaceStatus.SUSPENDED),
                        tuple("listing-active", Workspace.WorkspaceStatus.ACTIVE));
        assertThat(listed).extracting(WorkspaceListItemDTO::workspaceSlug).doesNotContain("listing-member");

        // The admin can open the administration: their own role answers, the workspace's data does not.
        webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/members/me", administered.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.role")
                .isEqualTo("ADMIN");
        webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/members", administered.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        // A suspended workspace the caller has no part in still answers as if it did not exist.
        Workspace foreign = createWorkspace("listing-foreign", "Listing foreign", "listing-f", AccountType.ORG, owner);
        workspaceLifecycleService.suspendWorkspace(foreign.getWorkspaceSlug());
        webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/members/me", foreign.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldRefuseToResumeAWorkspaceThatGitHubKeepsSuspended() {
        User owner = persistUser("github-suspended-owner");
        Workspace workspace =
                createWorkspace("github-suspended", "GitHub suspended", "github-suspended", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        Connection connection = new Connection(
                workspace,
                IntegrationKind.GITHUB,
                "7001",
                new ConnectionConfig.GitHubAppConfig(7001L, "github-suspended", null, Set.of()));
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        connection = connectionRepository.save(connection);
        attention.report(
                connection.getId(),
                workspace.getId(),
                IntegrationAttentionChangedEvent.Problem.PROVIDER_SUSPENDED,
                false);
        workspaceLifecycleService.suspendWorkspace(workspace.getWorkspaceSlug());

        webTestClient
                .patch()
                .uri("/workspaces/{workspaceSlug}/status", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceStatusRequestDTO(Workspace.WorkspaceStatus.ACTIVE))
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.detail")
                .value(detail -> assertThat(detail).asString().startsWith("GitHub has suspended the Hephaestus app"));

        assertThat(workspaceRepository.findById(workspace.getId()).orElseThrow().getStatus())
                .isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
    }

    @Test
    @WithAdminUser
    void suspendedWorkspaceCanBePurgedViaDeleteEndpoint() {
        User owner = persistUser("purge-suspended-owner");
        Workspace workspace =
                createWorkspace("purge-suspended", "Purge Suspended", "purge-suspended", AccountType.ORG, owner);
        ensureOwnerMembership(workspace);
        workspaceLifecycleService.suspendWorkspace(workspace.getWorkspaceSlug());

        webTestClient
                .delete()
                .uri("/workspaces/{workspaceSlug}", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        Workspace purged = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(purged.getStatus()).isEqualTo(Workspace.WorkspaceStatus.PURGED);
    }

    @Test
    @WithAdminUser
    void invalidWorkspaceSlugPathVariableReturnsConstraintViolationProblemDetail() {
        ProblemDetail problem = webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}", "INVALID SLUG")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody();

        assertThat(problem).isNotNull();
        assertThat(problem.getTitle()).isEqualTo("Validation failed");
        assertNotNull(problem.getProperties());
        assertThat(problem.getProperties().get("errors"))
                .asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .containsKey("workspaceSlug");
    }

    // Feature Flags

    @Test
    @WithAdminUser
    void newWorkspaceHasPracticeReviewsOffByDefault() {
        User owner = persistUser("feature-owner");
        Workspace workspace = createWorkspace("feature-defaults", "Defaults", "defaults", AccountType.ORG, owner);
        ensureAdminMembership(workspace);

        WorkspaceDTO dto = webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(dto).isNotNull();
        assertThat(dto.practicesEnabled()).isFalse();
        assertThat(dto.practiceReviewEventEnabled()).isTrue();
        assertThat(dto.practiceReviewRequestEnabled()).isTrue();
        assertThat(dto.teamMentorEnabled()).isFalse();
    }

    @Test
    @WithAdminUser
    void updateFeaturesRoundTripPersistsEveryFlag() {
        User owner = persistUser("feature-roundtrip-owner");
        Workspace workspace = createWorkspace("feature-roundtrip", "Roundtrip", "roundtrip", AccountType.ORG, owner);
        ensureAdminMembership(workspace);

        WorkspaceDTO patchResponse = webTestClient
                .patch()
                .uri("/workspaces/{workspaceSlug}/features", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceFeaturesRequestDTO(true, false, false, true))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(patchResponse).isNotNull();
        assertThat(patchResponse.practicesEnabled()).isTrue();
        assertThat(patchResponse.practiceReviewEventEnabled()).isFalse();
        assertThat(patchResponse.practiceReviewRequestEnabled()).isFalse();
        assertThat(patchResponse.teamMentorEnabled()).isTrue();

        WorkspaceDTO getResponse = webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(getResponse).isNotNull();
        assertThat(getResponse.practicesEnabled()).isTrue();
        assertThat(getResponse.practiceReviewEventEnabled()).isFalse();
        assertThat(getResponse.practiceReviewRequestEnabled()).isFalse();
        assertThat(getResponse.teamMentorEnabled()).isTrue();
    }

    @Test
    @WithAdminUser
    void updateFeaturesPartialUpdateOnlyChangesSpecifiedFlags() {
        User owner = persistUser("feature-partial-owner");
        Workspace workspace = createWorkspace("feature-partial", "Partial", "partial", AccountType.ORG, owner);
        ensureAdminMembership(workspace);

        WorkspaceDTO afterFirst = webTestClient
                .patch()
                .uri("/workspaces/{workspaceSlug}/features", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceFeaturesRequestDTO(null, false, null, true))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(afterFirst).isNotNull();
        assertThat(afterFirst.practiceReviewEventEnabled()).isFalse();
        assertThat(afterFirst.practicesEnabled()).isFalse();
        assertThat(afterFirst.practiceReviewRequestEnabled()).isTrue();

        // Turning practice reviews on leaves automatic reviews off
        WorkspaceDTO afterSecond = webTestClient
                .patch()
                .uri("/workspaces/{workspaceSlug}/features", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceFeaturesRequestDTO(true, null, null, null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(afterSecond).isNotNull();
        assertThat(afterSecond.practicesEnabled()).isTrue();
        assertThat(afterSecond.practiceReviewEventEnabled()).isFalse();
        assertThat(afterSecond.practiceReviewRequestEnabled()).isTrue();
        assertThat(afterSecond.teamMentorEnabled()).isTrue();
    }

    @Test
    @WithAdminUser
    void updateFeaturesExplicitFalseDisablesPreviouslyEnabledFlag() {
        User owner = persistUser("feature-disable-owner");
        Workspace workspace = createWorkspace("feature-disable", "Disable", "disable", AccountType.ORG, owner);
        ensureAdminMembership(workspace);

        webTestClient
                .patch()
                .uri("/workspaces/{workspaceSlug}/features", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceFeaturesRequestDTO(true, null, null, null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        // Explicitly turn practice reviews off — the triggers keep their values
        WorkspaceDTO afterDisable = webTestClient
                .patch()
                .uri("/workspaces/{workspaceSlug}/features", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceFeaturesRequestDTO(false, null, null, null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(afterDisable).isNotNull();
        assertThat(afterDisable.practicesEnabled()).isFalse();
        assertThat(afterDisable.practiceReviewEventEnabled()).isTrue();
        assertThat(afterDisable.practiceReviewRequestEnabled()).isTrue();
    }

    @Test
    @WithAdminUser
    void updateFeaturesTriggerModesRoundTrip() {
        User owner = persistUser("trigger-roundtrip-owner");
        Workspace workspace =
                createWorkspace("trigger-roundtrip", "Trigger Roundtrip", "trigger-roundtrip", AccountType.ORG, owner);
        ensureAdminMembership(workspace);

        // Defaults: auto=true, manual=true — disable auto only
        WorkspaceDTO afterDisableAuto = webTestClient
                .patch()
                .uri("/workspaces/{workspaceSlug}/features", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceFeaturesRequestDTO(null, false, null, null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(afterDisableAuto).isNotNull();
        assertThat(afterDisableAuto.practiceReviewEventEnabled()).isFalse();
        assertThat(afterDisableAuto.practiceReviewRequestEnabled()).isTrue();

        // Disable manual, re-enable auto
        WorkspaceDTO afterToggle = webTestClient
                .patch()
                .uri("/workspaces/{workspaceSlug}/features", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceFeaturesRequestDTO(null, true, false, null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(afterToggle).isNotNull();
        assertThat(afterToggle.practiceReviewEventEnabled()).isTrue();
        assertThat(afterToggle.practiceReviewRequestEnabled()).isFalse();

        WorkspaceDTO getResponse = webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(getResponse).isNotNull();
        assertThat(getResponse.practiceReviewEventEnabled()).isTrue();
        assertThat(getResponse.practiceReviewRequestEnabled()).isFalse();
    }

    @Test
    @WithMentorUser
    void shouldAnswerNotFoundWhenNonMemberUpdatesFeatures() {
        persistUser("mentor");

        User owner = persistUser("feature-auth-owner");
        Workspace workspace = createWorkspace("feature-auth", "Auth", "auth", AccountType.ORG, owner);
        // Conversation is intentionally NOT added as a workspace member

        webTestClient
                .patch()
                .uri("/workspaces/{workspaceSlug}/features", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceFeaturesRequestDTO(true, null, null, null))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    @WithMentorUser
    void shouldRefuseAMemberWithoutTheAdminRoleWhenTheyUpdateFeatures() {
        User mentor = persistUser("mentor");
        User owner = persistUser("feature-member-owner");
        Workspace workspace = createWorkspace("feature-member", "Member", "feature-member", AccountType.ORG, owner);
        ensureMembership(workspace, mentor, Membership.WorkspaceRole.MEMBER);

        webTestClient
                .patch()
                .uri("/workspaces/{workspaceSlug}/features", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceFeaturesRequestDTO(true, null, null, null))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void featureFlagsAreIncludedInWorkspaceListItems() {
        User owner = persistUser("feature-list-owner");
        Workspace workspace = createWorkspace("feature-list", "FeatureList", "feature-list", AccountType.ORG, owner);
        ensureAdminMembership(workspace);

        // Enable some features
        webTestClient
                .patch()
                .uri("/workspaces/{workspaceSlug}/features", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceFeaturesRequestDTO(true, null, null, null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        List<WorkspaceListItemDTO> workspaces = webTestClient
                .get()
                .uri("/workspaces")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(WorkspaceListItemDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(workspaces).isNotNull();
        WorkspaceListItemDTO item = workspaces.stream()
                .filter(ws -> "feature-list".equals(ws.workspaceSlug()))
                .findFirst()
                .orElseThrow();

        assertThat(item.practicesEnabled()).isTrue();
    }
}
