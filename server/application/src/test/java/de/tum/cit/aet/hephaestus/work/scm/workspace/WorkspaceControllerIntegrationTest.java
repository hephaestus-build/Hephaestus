package de.tum.cit.aet.hephaestus.work.scm.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.auditlog.internal.ConfigAuditRows;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProvisioning;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGitHub;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserTeamsDTO;
import de.tum.cit.aet.hephaestus.work.scm.workspace.gitlab.GitLabStoppedProjectDTO;
import de.tum.cit.aet.hephaestus.work.scm.workspace.gitlab.GitLabStoppedProjectService;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceController;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.dto.UpdateWorkspaceFeaturesRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.UpdateWorkspaceStatusRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceListItemDTO;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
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
    private ConnectionProvisioning connect;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ScriptedGitHub gitHub;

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
    private ConnectionProblemRecorder recorder;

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
                .containsKeys("workspaceSlug", "displayName", "accountLogin", "kind", "accessToken");
    }

    @Test
    @WithAdminUser
    void shouldRefuseADisplayNameWithADirectionOverrideAndStoreNoWorkspace() {
        var request = new CreateWorkspaceRequestDTO(
                "override-name",
                "Cups\u202E",
                "override-org",
                null,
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
                null,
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
    void shouldCreateAWorkspaceWithATokenOnlyAfterARecentSignIn() {
        long creator = accountId(persistUser("mentor"));

        var request = new CreateWorkspaceRequestDTO(
                "mentor-space",
                "Mentor Space",
                "mentor-org",
                null,
                IntegrationKind.GITHUB,
                "ghp_dummy_token_for_test",
                null,
                null,
                null);

        assertCredentialRefusal(
                webTestClient.post().uri("/workspaces").bodyValue(request), creator, "WORKSPACE_CREATION_WITH_TOKEN");
        assertThat(workspaceRepository.findByWorkspaceSlug("mentor-space")).isEmpty();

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

        Workspace created =
                workspaceRepository.findByWorkspaceSlug("mentor-space").orElseThrow();
        assertThat(jdbc.queryForList(
                        "SELECT actor_account_id FROM connection_audit WHERE workspace_id = ?"
                                + " AND event_type = 'PAT_PROVISIONED' AND actor_kind = 'USER'",
                        Long.class,
                        created.getId()))
                .containsExactly(creator);
    }

    /** The architecture test sees that the handler asks for the passkey, not that it asks before it writes. */
    @Test
    @WithMentorUser
    void shouldWriteNothingWhenWorkspaceCreationStillNeedsAPasskey() {
        long creator = accountId(persistUser("mentor"));
        setPasskeyProtection(creator, true);

        createGitHubWorkspace("passkey-space", "passkey-org", "ghp_dummy_token_for_test", null)
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.PASSKEY_REQUIRED.uri().toString());

        // A connection and a membership each reference their workspace, so without it neither exists.
        assertThat(workspaceRepository.findByWorkspaceSlug("passkey-space")).isEmpty();

        // The passkey was the only thing missing: the same request is accepted without the protection.
        setPasskeyProtection(creator, false);
        createGitHubWorkspace("passkey-space", "passkey-org", "ghp_dummy_token_for_test", null)
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);
    }

    private void setPasskeyProtection(long accountId, boolean enabled) {
        var account = accountRepository.findById(accountId).orElseThrow();
        account.setPasskeyProtectionEnabled(enabled);
        accountRepository.saveAndFlush(account);
    }

    /** A workspace that starts with a token GitHub refuses would never sync, and nobody would know why. */
    @Test
    @WithMentorUser
    void shouldCreateNoWorkspaceWhenGitHubDoesNotConfirmTheToken() {
        persistUser("mentor");
        gitHub.refuseToken("ghp_revoked_at_creation");
        gitHub.unknownAccount("no-such-org");

        createGitHubWorkspace("token-refused", "refused-org", "ghp_revoked_at_creation", null)
                .expectStatus()
                .isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT)
                .expectBody()
                .jsonPath("$.detail")
                .value(detail -> assertThat(detail).asString().startsWith("GitHub does not accept this token"));
        createGitHubWorkspace("account-unknown", "no-such-org", "ghp_dummy_token_for_test", null)
                .expectStatus()
                .isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT)
                .expectBody(Void.class);
        createGitHubWorkspace("other-server", "org", "ghp_dummy_token_for_test", "https://github.example.com")
                .expectStatus()
                .isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT)
                .expectBody(Void.class);

        for (String slug : List.of("token-refused", "account-unknown", "other-server")) {
            assertThat(workspaceRepository.findByWorkspaceSlug(slug)).isEmpty();
        }
    }

    /** The erasure of a person renames their workspace only if it is stored as a person's. */
    @Test
    @WithMentorUser
    void shouldStoreAPersonAsAPersonWhateverTheRequestSays() {
        persistUser("mentor");
        gitHub.person("octo-person");

        createGitHubWorkspace("person-space", "octo-person", "ghp_dummy_token_for_test", null)
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);

        assertThat(workspaceRepository.findByWorkspaceSlug("person-space"))
                .get()
                .extracting(Workspace::getAccountType)
                .isEqualTo(AccountType.USER);
    }

    private WebTestClient.ResponseSpec createGitHubWorkspace(
            String slug, String account, String token, @Nullable String serverUrl) {
        return webTestClient
                .post()
                .uri("/workspaces")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CreateWorkspaceRequestDTO(
                        slug, slug, account, null, IntegrationKind.GITHUB, token, serverUrl, null, null))
                .exchange();
    }

    @Test
    @WithMentorUser
    void createWorkspaceEndpointAssignsOwnerMembershipAndListsWorkspace() {
        User owner = persistUser("mentor");

        var request = new CreateWorkspaceRequestDTO(
                "controller-space",
                "Controller Space",
                "controller",
                null,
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
        assertThat(workspaces)
                .flatExtracting(WorkspaceListItemDTO::sites)
                .extracting(site -> ((ProviderReference.Visible) site).origin().provider())
                .containsOnly("GITHUB");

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
        connect.withToken(workspaceAlpha.getId(), new GitHubPatConfig(null), "alpha", "test-token", "alpha");
        connect.withToken(workspaceBeta.getId(), new GitHubPatConfig(null), "beta", "test-token", "beta");

        RepositoryToMonitor repository = new RepositoryToMonitor();
        repository.setNativeId(12345L);
        repository.setNameWithOwner("acme/unsynced-repo");
        repository.setWorkspaceId(workspaceAlpha.getId());
        WorkspaceTestFixtures.bindMonitor(repository, WorkspaceTestFixtures.sourceId(workspaceAlpha.getId()));
        repositoryToMonitorRepository.save(repository);

        for (String invalid : List.of("", "?connectionId=wrong", "?connectionId=9223372036854775808")) {
            webTestClient
                    .get()
                    .uri("/workspaces/{workspaceSlug}/repositories" + invalid, workspaceAlpha.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(Void.class);
        }
        webTestClient
                .get()
                .uri(
                        "/workspaces/{workspaceSlug}/repositories?connectionId={connectionId}",
                        workspaceAlpha.getWorkspaceSlug(),
                        WorkspaceTestFixtures.sourceId(workspaceBeta.getId()))
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.length()")
                .isEqualTo(0);

        for (var method : List.of(HttpMethod.POST, HttpMethod.DELETE)) {
            webTestClient
                    .method(method)
                    .uri(
                            "/workspaces/{slug}/repositories?nameWithOwner={path}&connectionId={id}",
                            workspaceAlpha.getWorkspaceSlug(),
                            repository.getNameWithOwner(),
                            WorkspaceTestFixtures.sourceId(workspaceBeta.getId()))
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isEqualTo(HttpStatus.CONFLICT)
                    .expectBody(Void.class);
        }
        String[] alphaRepositories = webTestClient
                .get()
                .uri(
                        "/workspaces/{workspaceSlug}/repositories?connectionId={connectionId}",
                        workspaceAlpha.getWorkspaceSlug(),
                        WorkspaceTestFixtures.sourceId(workspaceAlpha.getId()))
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String[].class)
                .returnResult()
                .getResponseBody();
        assertThat(alphaRepositories).isNotNull();
        assertThat(alphaRepositories).containsExactly("acme/unsynced-repo");
        User member = persistUser("repository-list-member");
        ensureMembership(workspaceAlpha, member, Membership.WorkspaceRole.MEMBER);
        webTestClient
                .get()
                .uri(
                        "/workspaces/{workspaceSlug}/repositories?connectionId={connectionId}",
                        workspaceAlpha.getWorkspaceSlug(),
                        WorkspaceTestFixtures.sourceId(workspaceAlpha.getId()))
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(member)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.length()")
                .isEqualTo(0);

        String[] betaRepositories = webTestClient
                .get()
                .uri(
                        "/workspaces/{workspaceSlug}/repositories?connectionId={connectionId}",
                        workspaceBeta.getWorkspaceSlug(),
                        WorkspaceTestFixtures.sourceId(workspaceBeta.getId()))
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
                        "/workspaces/{slug}/repositories?nameWithOwner={path}&connectionId={id}",
                        workspaceBeta.getWorkspaceSlug(),
                        "acme/unsynced-repo",
                        WorkspaceTestFixtures.sourceId(workspaceBeta.getId()))
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        webTestClient
                .delete()
                .uri(
                        "/workspaces/{slug}/repositories?nameWithOwner={path}&connectionId={id}",
                        workspaceAlpha.getWorkspaceSlug(),
                        "acme/unsynced-repo",
                        WorkspaceTestFixtures.sourceId(workspaceAlpha.getId()))
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(repositoryToMonitorRepository.findById(repository.getId())).isEmpty();

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspaceAlpha.getId()))
                .isEmpty();
    }

    private void seedGitHubAppConnection(Workspace workspace) {
        Connection connection =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(100L, null));
        connection.setDisplayName("app-token");
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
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
                null,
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
        connect.withToken(workspaceAlpha.getId(), new GitHubPatConfig(null), "alpha", "test-token", "alpha");
        connect.withToken(workspaceBeta.getId(), new GitHubPatConfig(null), "beta", "test-token", "beta");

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
        webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/users", workspaceAlpha.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(contributor)))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);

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
        connect.withToken(
                workspace.getId(),
                new GitHubPatConfig(null),
                "repo-conflict",
                "ghp_dummy_token_for_test",
                "repo-conflict-" + workspace.getId());

        RepositoryToMonitor repository = new RepositoryToMonitor();
        repository.setNativeId(12345L);
        repository.setNameWithOwner("acme/test-repo");
        repository.setWorkspaceId(workspace.getId());
        WorkspaceTestFixtures.bindMonitor(repository, WorkspaceTestFixtures.sourceId(workspace.getId()));
        repositoryToMonitorRepository.save(repository);

        ProblemDetail problem = webTestClient
                .post()
                .uri(
                        "/workspaces/{slug}/repositories?nameWithOwner={path}&connectionId={id}",
                        workspace.getWorkspaceSlug(),
                        "acme/test-repo",
                        WorkspaceTestFixtures.sourceId(workspace.getId()))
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
    void shouldKeepTheOtherGitLabHostsSelectionAndMonitorWhenTheSameProjectNumberIsStopped() {
        Workspace workspace = seedActiveGitLabWorkspace("two-hosts", 7101L);
        long id = workspace.getId();
        long first = WorkspaceTestFixtures.sourceId(id);
        var other = new Connection(id, IntegrationKind.GITLAB, new GitLabConfig("https://peer.example.org", 42L, null));
        ConnectionFixtures.reachState(other, ConnectionState.ACTIVE);
        long second = connectionRepository.saveAndFlush(other).getId();
        String path = "two-hosts/kept-project";
        var peer = new RepositoryToMonitor();
        peer.setNameWithOwner(path);
        peer.setNativeId(7101L);
        peer.setWorkspaceId(id);
        WorkspaceTestFixtures.bindMonitor(peer, second);
        repositoryToMonitorRepository.saveAndFlush(peer);

        String selection = "/workspaces/two-hosts/repositories/selection?connectionId={connectionId}";
        webTestClient
                .patch()
                .uri(selection, first)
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
                .uri(selection, second)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.repositorySelection")
                .isEqualTo("ALL");

        webTestClient
                .delete()
                .uri("/workspaces/two-hosts/repositories?connectionId={id}&nameWithOwner={path}", first, path)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        id, first, path))
                .isEmpty();
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        id, second, path))
                .isPresent();
    }

    @Test
    @WithAdminUser
    void shouldReadAllProjectsWhenAnActiveGitLabWorkspaceFollowsItsWholeGroup() {
        Workspace workspace = seedActiveGitLabWorkspace("selection-read", 7101L);

        webTestClient
                .get()
                .uri(
                        "/workspaces/{workspaceSlug}/repositories/selection?connectionId={connectionId}",
                        workspace.getWorkspaceSlug(),
                        WorkspaceTestFixtures.sourceId(workspace.getId()))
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
                .findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        workspace.getId(),
                        WorkspaceTestFixtures.sourceId(workspace.getId()),
                        "selection-narrow/kept-project")
                .orElseThrow();

        webTestClient
                .patch()
                .uri(
                        "/workspaces/{workspaceSlug}/repositories/selection?connectionId={connectionId}",
                        workspace.getWorkspaceSlug(),
                        WorkspaceTestFixtures.sourceId(workspace.getId()))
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
                .uri(
                        "/workspaces/{workspaceSlug}/repositories/selection?connectionId={connectionId}",
                        workspace.getWorkspaceSlug(),
                        WorkspaceTestFixtures.sourceId(workspace.getId()))
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.repositorySelection")
                .isEqualTo("SELECTED");

        Workspace narrowed = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(WorkspaceTestFixtures.selectionOf(narrowed.getId())).isEqualTo(RepositorySelection.SELECTED);

        RepositoryToMonitor kept =
                repositoryToMonitorRepository.findById(monitor.getId()).orElseThrow();
        assertThat(kept.getNameWithOwner()).isEqualTo("selection-narrow/kept-project");
        assertThat(kept.getNativeId()).isEqualTo(7201L);

        String[] monitored = webTestClient
                .get()
                .uri(
                        "/workspaces/{workspaceSlug}/repositories?connectionId={connectionId}",
                        workspace.getWorkspaceSlug(),
                        WorkspaceTestFixtures.sourceId(workspace.getId()))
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
                    .uri(
                            "/workspaces/{workspaceSlug}/repositories/selection?connectionId={connectionId}",
                            workspace.getWorkspaceSlug(),
                            WorkspaceTestFixtures.sourceId(workspace.getId()))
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
                .uri(
                        "/workspaces/{workspaceSlug}/repositories/selection?connectionId={connectionId}",
                        workspace.getWorkspaceSlug(),
                        WorkspaceTestFixtures.sourceId(workspace.getId()))
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.repositorySelection")
                .isEqualTo("ALL");
        assertThat(WorkspaceTestFixtures.selectionOf(workspace.getId())).isEqualTo(RepositorySelection.ALL);
        assertThat(repositoryToMonitorRepository.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        workspace.getId(),
                        WorkspaceTestFixtures.sourceId(workspace.getId()),
                        "selection-audit/kept-project"))
                .hasValueSatisfying(monitor -> assertThat(monitor.getNativeId()).isEqualTo(7301L));
        // The repeated narrowing changed nothing, so it recorded nothing.
        AuditedRequestCheck.acceptUnchanged(ScmWorkspaceController.class, "updateGitLabRepositorySelection");
        assertThat(selectionChanges(workspace))
                .containsExactly(
                        new ConfigAuditRows.Row(
                                workspace.getId().toString(),
                                "UPDATED",
                                "{\"projects\":\"ALL\"}",
                                "{\"projects\":\"SELECTED\"}",
                                actor),
                        new ConfigAuditRows.Row(
                                workspace.getId().toString(),
                                "UPDATED",
                                "{\"projects\":\"SELECTED\"}",
                                "{\"projects\":\"ALL\"}",
                                actor));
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
        Connection slack =
                new Connection(joined.getId(), IntegrationKind.SLACK, new SlackConfig("T-answer", "Engineering", null));
        ConnectionFixtures.reachState(slack, ConnectionState.ACTIVE);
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
                        "boardReviewsEnabled",
                        "hasRoster",
                        "hasScmIdentity",
                        "ownActivitySources")
                .containsEntry("hasRoster", false)
                .hasEntrySatisfying("hasScmIdentity", value -> assertThat(value).isInstanceOf(Boolean.class));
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
                    .uri(
                            "/workspaces/{workspaceSlug}/repositories/selection?connectionId={connectionId}",
                            refused.getWorkspaceSlug(),
                            WorkspaceTestFixtures.sourceId(refused.getId()))
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isEqualTo(expected)
                    .expectBody(Void.class);
            webTestClient
                    .patch()
                    .uri(
                            "/workspaces/{workspaceSlug}/repositories/selection?connectionId={connectionId}",
                            refused.getWorkspaceSlug(),
                            WorkspaceTestFixtures.sourceId(refused.getId()))
                    .headers(TestAuthUtils.withCurrentUser())
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of("repositorySelection", "SELECTED"))
                    .exchange()
                    .expectStatus()
                    .isEqualTo(expected)
                    .expectBody(Void.class);
            assertThat(WorkspaceTestFixtures.selectionOf(refused.getId())).isEqualTo(RepositorySelection.ALL);
            assertThat(selectionChanges(refused)).isEmpty();
        }

        webTestClient
                .patch()
                .uri(
                        "/workspaces/{workspaceSlug}/repositories/selection?connectionId={connectionId}",
                        administered.getWorkspaceSlug(),
                        WorkspaceTestFixtures.sourceId(administered.getId()))
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("repositorySelection", "SELECTED"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.repositorySelection")
                .isEqualTo("SELECTED");
        assertThat(WorkspaceTestFixtures.selectionOf(administered.getId())).isEqualTo(RepositorySelection.SELECTED);
        assertThat(selectionChanges(administered))
                .extracting(ConfigAuditRows.Row::actorAccountId)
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
        Workspace disconnected = seedActiveGitLabWorkspace("selection-disconnected", 7601L);
        ConnectionFixtures.end(
                connectionLifecycle,
                connectionRepository
                        .findActive(disconnected.getId(), IntegrationKind.GITLAB)
                        .orElseThrow());

        for (Workspace refused : List.of(gitHub, disconnected)) {
            webTestClient
                    .get()
                    .uri(
                            "/workspaces/{workspaceSlug}/repositories/selection?connectionId={connectionId}",
                            refused.getWorkspaceSlug(),
                            WorkspaceTestFixtures.sourceId(refused.getId()))
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isEqualTo(HttpStatus.CONFLICT)
                    .expectBody(Void.class);
            ProblemDetail problem = webTestClient
                    .patch()
                    .uri(
                            "/workspaces/{workspaceSlug}/repositories/selection?connectionId={connectionId}",
                            refused.getWorkspaceSlug(),
                            WorkspaceTestFixtures.sourceId(refused.getId()))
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
            assertThat(problem.getDetail()).contains("This GitLab connection is unavailable");
            assertThat(WorkspaceTestFixtures.selectionOf(refused.getId())).isNotEqualTo(RepositorySelection.SELECTED);
        }
    }

    @Test
    @WithAdminUser
    void shouldRejectAProjectSelectionRequestWithoutAKnownSelection() {
        Workspace workspace = seedActiveGitLabWorkspace("selection-invalid", 7501L);

        for (String body : List.of("{}", "{\"repositorySelection\":null}", "{\"repositorySelection\":\"SOME\"}")) {
            webTestClient
                    .patch()
                    .uri(
                            "/workspaces/{workspaceSlug}/repositories/selection?connectionId={connectionId}",
                            workspace.getWorkspaceSlug(),
                            WorkspaceTestFixtures.sourceId(workspace.getId()))
                    .headers(TestAuthUtils.withCurrentUser())
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(body)
                    .exchange()
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(Void.class);
        }

        assertThat(WorkspaceTestFixtures.selectionOf(workspace.getId())).isEqualTo(RepositorySelection.ALL);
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
                        "SELECT entry_id FROM privacy_journal WHERE kind='REPOSITORY_REMOVED' AND"
                                + " refs->>'workspaceId'=?",
                        UUID.class,
                        workspaceRef))
                .isEmpty();
        Long repositoryId = jdbc.queryForObject("SELECT source_id FROM item WHERE id=?", Long.class, administeredRoot);
        UUID joinedReceipt = gitLabStoppedProjectService
                .getStoppedProjects(joined.getId(), WorkspaceTestFixtures.sourceId(joined.getId()))
                .getFirst()
                .stopReceipt();

        webTestClient
                .get()
                .uri(
                        "/workspaces/{workspaceSlug}/repositories/stopped?connectionId={connectionId}",
                        joined.getWorkspaceSlug(),
                        WorkspaceTestFixtures.sourceId(joined.getId()))
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        webTestClient
                .delete()
                .uri(
                        "/workspaces/{workspaceSlug}/repositories/stopped/{repositoryItemId}?stopReceipt={stopReceipt}&connectionId={connectionId}",
                        joined.getWorkspaceSlug(),
                        joinedRoot,
                        joinedReceipt,
                        WorkspaceTestFixtures.sourceId(joined.getId()))
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        // The administered workspace cannot reach the other workspace's kept project by its ID.
        webTestClient
                .delete()
                .uri(
                        "/workspaces/{workspaceSlug}/repositories/stopped/{repositoryItemId}?stopReceipt={stopReceipt}&connectionId={connectionId}",
                        administered.getWorkspaceSlug(),
                        joinedRoot,
                        joinedReceipt,
                        WorkspaceTestFixtures.sourceId(administered.getId()))
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(kept(joined, joinedRoot)).isTrue();

        List<GitLabStoppedProjectDTO> listed = webTestClient
                .get()
                .uri(
                        "/workspaces/{workspaceSlug}/repositories/stopped?connectionId={connectionId}",
                        administered.getWorkspaceSlug(),
                        WorkspaceTestFixtures.sourceId(administered.getId()))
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
            assertThat(project.pathWithNamespace()).isEqualTo("stopped-administered/kept-project");
        });
        webTestClient
                .delete()
                .uri(
                        "/workspaces/{workspaceSlug}/repositories/stopped/{repositoryItemId}?stopReceipt={stopReceipt}&connectionId={connectionId}",
                        administered.getWorkspaceSlug(),
                        administeredRoot,
                        listed.getFirst().stopReceipt(),
                        WorkspaceTestFixtures.sourceId(administered.getId()))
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
                .containsExactly(new ConfigAuditRows.Row(
                        "7702", "DELETED", "{\"gitlabProjectId\":7702}", null, accountId(mentor)));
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
                            "/workspaces/{workspaceSlug}/repositories/stopped/{repositoryItemId}?stopReceipt={stopReceipt}&connectionId={connectionId}",
                            workspace.getWorkspaceSlug(),
                            root,
                            receipt,
                            WorkspaceTestFixtures.sourceId(workspace.getId()))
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
                        "/workspaces/{workspaceSlug}/repositories/stopped/{repositoryItemId}?stopReceipt={stopReceipt}&connectionId={connectionId}",
                        workspace.getWorkspaceSlug(),
                        root,
                        receipt,
                        WorkspaceTestFixtures.sourceId(workspace.getId()))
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
        repository.setProviderId(Objects.requireNonNull(ensureGitLabProvider().getId()));
        repository.setName("kept-project");
        repository.setNameWithOwner(name);
        repository.setHtmlUrl("https://gitlab.com/" + name);
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository = repositoryRepository.saveAndFlush(repository);
        RepositoryToMonitor monitor = repositoryToMonitorRepository
                .findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), name)
                .orElseThrow();
        syncTargetProvider.reconcileSyncTargetIdentity(monitor.getId(), nativeId, name);
        long root = itemRepository
                .findOnConnection(
                        workspace.getId(),
                        "scm.repository",
                        Objects.requireNonNull(repository.getId()),
                        monitor.getConnectionId())
                .orElseThrow()
                .getId();
        workspaceRepositoryMonitorService.removeRepositoryFromMonitor(
                workspace.getWorkspaceSlug(), monitor.getConnectionId(), name);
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
        return gitLabStoppedProjectService
                .getStoppedProjects(workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()))
                .stream()
                .filter(project -> project.repositoryItemId().equals(String.valueOf(root)))
                .findFirst()
                .orElseThrow()
                .stopReceipt();
    }

    private List<ConfigAuditRows.Row> stoppedProjectRemovals(Workspace workspace) {
        return ConfigAuditRows.of(jdbc, workspace.getId(), "STOPPED_PROJECT_WORK");
    }

    private List<ConfigAuditRows.Row> selectionChanges(Workspace workspace) {
        return ConfigAuditRows.of(jdbc, workspace.getId(), "PROJECT_SELECTION");
    }

    // GitLab creation follows every project of the group unless the creator selects projects.
    private Workspace seedActiveGitLabWorkspace(String slug, long projectNativeId) {
        User owner = persistUser(slug + "-owner");
        Workspace workspace = createWorkspace(slug, "Selection " + slug, slug, AccountType.ORG, owner);
        ensureOwnerMembership(workspace);
        connectActivitySource(workspace, ensureGitLabProvider());
        WorkspaceTestFixtures.selectRepositories(workspace, RepositorySelection.ALL);

        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setNameWithOwner(slug + "/kept-project");
        monitor.setNativeId(projectNativeId);
        monitor.setWorkspaceId(workspace.getId());
        WorkspaceTestFixtures.bindMonitor(monitor, WorkspaceTestFixtures.sourceId(workspace.getId()));
        repositoryToMonitorRepository.save(monitor);
        workspaceRepository.save(workspace);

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
                .uri("/workspaces/{workspaceSlug}/repositories?connectionId=1", workspace.getWorkspaceSlug())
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
    void shouldResumeAWorkspaceWhileGitHubSuspendsTheApp() {
        User owner = persistUser("github-suspended-owner");
        Workspace workspace =
                createWorkspace("github-suspended", "GitHub suspended", "github-suspended", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        Connection connection =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(7001L, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection = connectionRepository.save(connection);
        recorder.report(connection.getId(), workspace.getId(), ConnectionProblemType.PROVIDER_SUSPENDED, false);
        workspaceLifecycleService.suspendWorkspace(workspace.getWorkspaceSlug());

        webTestClient
                .patch()
                .uri("/workspaces/{workspaceSlug}/status", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceStatusRequestDTO(Workspace.WorkspaceStatus.ACTIVE))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(workspaceRepository.findById(workspace.getId()).orElseThrow().getStatus())
                .isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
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
        // One row names the request of the owner, and one the end of the deletion.
        AuditedRequestCheck.acceptBulk(WorkspaceController.class, "purgeWorkspace", 2);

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
        assertThat(dto.boardReviewsEnabled()).isFalse();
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
        assertThat(patchResponse.boardReviewsEnabled()).isTrue();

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
        assertThat(getResponse.boardReviewsEnabled()).isTrue();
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
        assertThat(afterSecond.boardReviewsEnabled()).isTrue();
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
