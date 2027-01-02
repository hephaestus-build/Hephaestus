package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.audit.ConfigAuditRows;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring.ConnectionProjectController;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring.GitLabStoppedProjectService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.sync.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceController;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.UpdateWorkspaceFeaturesRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.UpdateWorkspaceStatusRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.WorkspaceDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.WorkspaceListItemDTO;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
        workspaceRepositoryMonitorService = fixtureSql.asWorkspaceCaller(workspaceRepositoryMonitorService);
        gitLabStoppedProjectService = fixtureSql.asWorkspaceCaller(gitLabStoppedProjectService);
        persistUser("admin");
    }

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    private ConnectedProjectRepository connectedProjects;

    private WorkspaceLifecycleService workspaceLifecycleService;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private SyncTargetProvider syncTargetProvider;

    private WorkspaceRepositoryMonitorService workspaceRepositoryMonitorService;

    private GitLabStoppedProjectService gitLabStoppedProjectService;

    @Autowired
    private TransactionTemplate transactions;

    private ConnectionProblemRecorder recorder;

    /** Each call of this test binds the workspace that it names. */
    @Autowired
    void callers(
            FixtureSql fixtures,
            ConnectedProjectRepository connectedProjects,
            WorkspaceLifecycleService workspaceLifecycleService,
            WorkspaceRepositoryMonitorService workspaceRepositoryMonitorService,
            GitLabStoppedProjectService gitLabStoppedProjectService,
            ConnectionProblemRecorder recorder) {
        this.connectedProjects = fixtures.asWorkspaceCaller(connectedProjects);
        this.workspaceLifecycleService = fixtures.asWorkspaceCaller(workspaceLifecycleService);
        this.workspaceRepositoryMonitorService = fixtures.asWorkspaceCaller(workspaceRepositoryMonitorService);
        this.gitLabStoppedProjectService = fixtures.asWorkspaceCaller(gitLabStoppedProjectService);
        this.recorder = fixtures.asWorkspaceCaller(recorder);
    }

    @Test
    @WithAdminUser
    void createWorkspaceWithInvalidPayloadReturnsValidationProblemDetail() {
        var request = Map.of("workspaceSlug", "INVALID SLUG", "displayName", "");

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
                .containsOnlyKeys("workspaceSlug", "displayName");
    }

    @Test
    @WithAdminUser
    void shouldRefuseADisplayNameWithADirectionOverrideAndStoreNoWorkspace() {
        var request = new CreateWorkspaceRequestDTO("override-name", "Cups\u202E");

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

        var request = new CreateWorkspaceRequestDTO("unauthenticated", "Unauthenticated");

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
    void shouldCreateAWorkspaceOnlyAfterARecentSignIn() {
        long creator = accountId(persistUser("mentor"));

        var request = new CreateWorkspaceRequestDTO("mentor-space", "Mentor Space");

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

        assertThat(workspaceRepository.findByWorkspaceSlug("mentor-space")).isPresent();
    }

    /** The architecture test sees that the handler asks for the passkey, not that it asks before it writes. */
    @Test
    @WithMentorUser
    void shouldWriteNothingWhenWorkspaceCreationStillNeedsAPasskey() {
        long creator = accountId(persistUser("mentor"));
        setPasskeyProtection(creator, true);

        postWorkspace(Map.of("workspaceSlug", "passkey-space", "displayName", "Passkey"))
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.PASSKEY_REQUIRED.uri().toString());

        // A membership references its workspace, so without it none exists.
        assertThat(workspaceRepository.findByWorkspaceSlug("passkey-space")).isEmpty();

        // The passkey was the only thing missing: the same request is accepted without the protection.
        setPasskeyProtection(creator, false);
        postWorkspace(Map.of("workspaceSlug", "passkey-space", "displayName", "Passkey"))
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);
    }

    private void setPasskeyProtection(long accountId, boolean enabled) {
        var account = accountRepository.findById(accountId).orElseThrow();
        account.setPasskeyProtectionEnabled(enabled);
        accountRepository.saveAndFlush(account);
    }

    /** A caller of an earlier release sends a token. It must not get a workspace without its connection. */
    @Test
    @WithMentorUser
    void shouldRefuseATokenAndCreateNoWorkspace() {
        persistUser("mentor");

        postWorkspace(Map.of(
                        "workspaceSlug",
                        "with-token",
                        "displayName",
                        "With token",
                        "accountLogin",
                        "team",
                        "kind",
                        "GITLAB",
                        "accessToken",
                        "glpat-refused"))
                .expectStatus()
                .isBadRequest()
                .expectBody(String.class)
                .value(answer -> assertThat(answer).doesNotContain("glpat-refused"));

        assertThat(workspaceRepository.findByWorkspaceSlug("with-token")).isEmpty();
    }

    private WebTestClient.ResponseSpec postWorkspace(Map<String, String> body) {
        return webTestClient
                .post()
                .uri("/workspaces")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    @Test
    @WithMentorUser
    void createWorkspaceEndpointAssignsOwnerMembershipAndListsWorkspace() {
        ProviderUser owner = persistUser("mentor");

        var request = new CreateWorkspaceRequestDTO("controller-space", "Controller Space");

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
        assertThat(workspace.serverUrl()).isNull();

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
        assertThat(workspaces).flatExtracting(WorkspaceListItemDTO::sites).isEmpty();

        var membership = workspaceMembershipRepository
                .findByWorkspace_IdAndId_AccountId(workspace.id(), accountId(owner))
                .orElseThrow(() -> new AssertionError("Owner membership not created"));
        assertThat(membership.getRole()).isEqualTo(Membership.WorkspaceRole.OWNER);
    }

    @Test
    @WithAdminUser
    void listWorkspacesIsSortedByDisplayNameAndGivesTheCallersOwnRole() {
        ProviderUser ownerAlpha = persistUser("sorted-alpha-owner");
        ProviderUser ownerZulu = persistUser("sorted-zulu-owner");
        ProviderUser ownerBravo = persistUser("sorted-bravo-owner");

        Workspace workspaceZulu =
                createWorkspace("sorted-zulu", "Zulu Workspace", "sorted-zulu", AccountType.ORG, ownerZulu);
        Workspace workspaceAlpha =
                createWorkspace("sorted-alpha", "Alpha Workspace", "sorted-alpha", AccountType.ORG, ownerAlpha);
        Workspace workspaceBravo =
                createWorkspace("sorted-bravo", "Bravo Workspace", "sorted-bravo", AccountType.ORG, ownerBravo);

        ensureOwnerMembership(workspaceZulu);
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
                .extracting(WorkspaceListItemDTO::workspaceSlug, WorkspaceListItemDTO::role)
                .containsExactly(
                        tuple("sorted-alpha", Membership.WorkspaceRole.ADMIN),
                        tuple("sorted-bravo", Membership.WorkspaceRole.ADMIN),
                        tuple("sorted-zulu", Membership.WorkspaceRole.OWNER));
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
        ProviderUser owner = persistUser("duplicate-owner");
        createWorkspace("duplicate-space", "Duplicate", "duplicate", AccountType.ORG, owner);

        var request = new CreateWorkspaceRequestDTO("duplicate-space", "Duplicate");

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
    void shouldKeepTheOtherGitLabHostsSelectionAndMonitorWhenTheSameProjectNumberIsStopped() {
        Workspace workspace = seedActiveGitLabWorkspace("two-hosts", 7101L);
        long id = workspace.getId();
        long first = WorkspaceTestFixtures.sourceId(id);
        var other = new Connection(id, IntegrationKind.GITLAB, new GitLabConfig("https://peer.example.org", 42L, null));
        ConnectionFixtures.reachState(other, ConnectionState.ACTIVE);
        long second = connectionRepository.saveAndFlush(other).getId();
        String path = "two-hosts/kept-project";
        connectedProjects.saveAndFlush(ConnectedProjectFixtures.connected(id, second, path, 7101L));

        includeNewProjects(workspace, first, false);
        webTestClient
                .get()
                .uri("/workspaces/two-hosts/connections/{connectionId}/projects", second)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.newProjects")
                .isEqualTo(true);

        workspaceRepositoryMonitorService.removeRepositoryFromMonitor("two-hosts", first, path);
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(id, first, path))
                .isEmpty();
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(id, second, path))
                .isPresent();
    }

    @Test
    @WithAdminUser
    void shouldKeepTheIncludedProjectsWhenAnAdminLeavesNewOnesOut() {
        Workspace workspace = seedActiveGitLabWorkspace("selection-narrow", 7201L);

        includeNewProjects(workspace, false)
                .jsonPath("$.projects.length()")
                .isEqualTo(1)
                .jsonPath("$.projects[0].nativeId")
                .isEqualTo("7201")
                .jsonPath("$.projects[0].path")
                .isEqualTo("selection-narrow/kept-project");

        assertThat(WorkspaceTestFixtures.selectionOf(workspace.getId())).isEqualTo(RepositorySelection.SELECTED);
    }

    @Test
    @WithAdminUser
    void shouldRecordEachRealChangeWithItsActorWhenAnOwnerNarrowsRepeatsAndWidens() {
        Workspace workspace = seedActiveGitLabWorkspace("selection-audit", 7301L);
        long actor =
                Objects.requireNonNull(ensureOwnerMembership(workspace).getId().getAccountId());

        for (boolean newProjects : List.of(false, false, true)) {
            includeNewProjects(workspace, newProjects);
        }

        assertThat(WorkspaceTestFixtures.selectionOf(workspace.getId())).isEqualTo(RepositorySelection.ALL);
        assertThat(connectedProjects.findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        workspace.getId(),
                        WorkspaceTestFixtures.sourceId(workspace.getId()),
                        "selection-audit/kept-project"))
                .hasValueSatisfying(monitor -> assertThat(monitor.getNativeId()).isEqualTo(7301L));
        // The repeated narrowing changed nothing, so it recorded nothing.
        AuditedRequestCheck.acceptUnchanged(ConnectionProjectController.class, "updateConnectionProjects");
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
        ProviderUser mentor = persistUser("mentor");
        Workspace joined = createWorkspace(
                "answer-member", "Answer member", "answer-member", AccountType.ORG, persistUser("answer-member-owner"));
        ensureMembership(joined, mentor, Membership.WorkspaceRole.MEMBER);
        connectActivitySource(
                joined, source == IdentityProviderType.GITHUB ? ensureGitHubProvider() : ensureGitLabProvider());
        Connection slack = ConnectionFixtures.slack(joined.getId(), new SlackConfig("T-answer", "Engineering", null));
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
                        "status",
                        "accountLogin",
                        "kind",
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
    void shouldRemoveTheKeptWorkOnlyInTheWorkspaceOfTheProjectAndRecordWhoDidIt() {
        ProviderUser mentor = persistUser("mentor");
        Workspace other = seedActiveGitLabWorkspace("stopped-other", 7701L);
        Workspace administered = seedActiveGitLabWorkspace("stopped-administered", 7702L);
        ensureMembership(administered, mentor, Membership.WorkspaceRole.ADMIN);
        long otherRoot = stopKeptProject(other, 7701L);
        long root = stopKeptProject(administered, 7702L);
        UUID receipt = listedReceipt(administered, root);
        long repositoryId = projectRow(administered.getId(), root);

        // An end of what the connection does not include changes nothing, also if another workspace keeps it.
        endProject(administered, 7701L, listedReceipt(other, otherRoot))
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        AuditedRequestCheck.acceptUnchanged(ConnectionProjectController.class, "endConnectionProject");
        assertThat(kept(other, otherRoot)).isTrue();
        assertThat(kept(administered, root)).isTrue();

        endProject(administered, 7702L, receipt).expectStatus().isNoContent().expectBody(Void.class);

        assertThat(kept(administered, root)).isFalse();
        assertThat(kept(other, otherRoot)).isTrue();
        assertThat(fixtureRows.queryForList(
                        "SELECT refs->>'repositoryId' FROM privacy_journal WHERE kind='REPOSITORY_REMOVED'"
                                + " AND refs->>'workspaceId'=? AND entry_id=?",
                        String.class,
                        administered.getId().toString(),
                        receipt))
                .containsExactly(Long.toString(repositoryId));
        assertThat(stoppedProjectRemovals(administered))
                .containsExactly(new ConfigAuditRows.Row(
                        "7702", "DELETED", "{\"gitlabProjectId\":7702}", null, accountId(mentor)));
    }

    @Test
    @WithAdminUser
    void shouldReturnAConflictAndKeepStoppedWorkWhenAnotherTransactionClaimsItsSource() throws Exception {
        Workspace workspace = seedActiveGitLabWorkspace("stopped-conflict", 7901L);
        long root = stopKeptProject(workspace, 7901L);
        long repositoryId = projectRow(workspace.getId(), root);
        UUID receipt = listedReceipt(workspace, root);
        var claimed = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            var claim = executor.submit(OrganizationJobs.capture(() -> transactions.executeWithoutResult(status -> {
                assertThat(projects.acquireIndexClaim(repositoryId)).contains(repositoryId);
                claimed.countDown();
                try {
                    assertThat(release.await(20, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
            })));
            assertThat(claimed.await(20, TimeUnit.SECONDS)).isTrue();

            ProblemDetail problem = endProject(workspace, 7901L, receipt)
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
            assertThat(projects.findById(repositoryId)).isPresent();
            assertThat(stoppedProjectRemovals(workspace)).isEmpty();
            release.countDown();
            claim.get(20, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(20, TimeUnit.SECONDS)).isTrue();
        }

        endProject(workspace, 7901L, receipt).expectStatus().isNoContent().expectBody(Void.class);
        assertThat(kept(workspace, root)).isFalse();
        assertThat(stoppedProjectRemovals(workspace)).hasSize(1);
    }

    private WebTestClient.BodyContentSpec includeNewProjects(Workspace workspace, boolean newProjects) {
        return includeNewProjects(workspace, WorkspaceTestFixtures.sourceId(workspace.getId()), newProjects);
    }

    private WebTestClient.BodyContentSpec includeNewProjects(
            Workspace workspace, long connectionId, boolean newProjects) {
        return webTestClient
                .patch()
                .uri(
                        "/workspaces/{workspaceSlug}/connections/{connectionId}/projects",
                        workspace.getWorkspaceSlug(),
                        connectionId)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("newProjects", newProjects))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.newProjects")
                .isEqualTo(newProjects);
    }

    private WebTestClient.ResponseSpec endProject(Workspace workspace, long nativeId, UUID version) {
        return webTestClient
                .delete()
                .uri(
                        "/workspaces/{workspaceSlug}/connections/{connectionId}/projects/{nativeId}?version={version}",
                        workspace.getWorkspaceSlug(),
                        WorkspaceTestFixtures.sourceId(workspace.getId()),
                        nativeId,
                        version)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }

    /** Indexes the seeded project, then stops it, so the workspace keeps the item of the project. */
    private long stopKeptProject(Workspace workspace, long nativeId) {
        String name = workspace.getWorkspaceSlug() + "/kept-project";
        var project = StoredWorkFixtures.place(jdbc, ensureGitLabProvider(), name, nativeId, "PUBLIC");
        var monitor = connectedProjects
                .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), name)
                .orElseThrow();
        OrganizationJobs.workspace(workspace.getId())
                .run(() -> syncTargetProvider.reconcileSyncTargetIdentity(monitor.getId(), nativeId, name));
        long root = Objects.requireNonNull(fixtureRows.queryForObject(
                """
                SELECT i.id FROM item i JOIN item_connection c ON c.workspace_id=i.workspace_id AND c.item_id=i.id
                WHERE i.workspace_id=? AND c.connection_id=? AND i.kind='gitlab.project'
                    AND i.server_id=? AND i.native_id=?
                """,
                Long.class,
                workspace.getId(),
                monitor.getConnectionId(),
                project.serverId(),
                Long.toString(nativeId)));
        workspaceRepositoryMonitorService.removeRepositoryFromMonitor(
                workspace.getWorkspaceSlug(), monitor.getConnectionId(), name);
        return root;
    }

    private long projectRow(long workspaceId, long root) {
        return Objects.requireNonNull(fixtureRows.queryForObject("""
                SELECT p.id FROM item i JOIN gitlab.project p
                    ON p.server_id=i.server_id AND CAST(p.native_id AS text)=i.native_id
                WHERE i.workspace_id=? AND i.id=? AND i.kind='gitlab.project'
                """, Long.class, workspaceId, root));
    }

    private boolean kept(Workspace workspace, long root) {
        return OrganizationJobs.workspace(workspace.getId())
                        .call(() -> itemRepository.findByIdAndWorkspaceId(root, workspace.getId()))
                        .orElseThrow()
                        .getRemovedAt()
                == null;
    }

    private UUID listedReceipt(Workspace workspace, long root) {
        return gitLabStoppedProjectService
                .getStoppedProjects(workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()))
                .stream()
                .filter(project -> project.itemId() == root)
                .findFirst()
                .orElseThrow()
                .receipt();
    }

    private List<ConfigAuditRows.Row> stoppedProjectRemovals(Workspace workspace) {
        return ConfigAuditRows.of(jdbc, workspace.getId(), "STOPPED_PROJECT_WORK");
    }

    private List<ConfigAuditRows.Row> selectionChanges(Workspace workspace) {
        return ConfigAuditRows.of(jdbc, workspace.getId(), "PROJECT_SELECTION");
    }

    // GitLab creation follows every project of the group unless the creator selects projects.
    private Workspace seedActiveGitLabWorkspace(String slug, long projectNativeId) {
        ProviderUser owner = persistUser(slug + "-owner");
        Workspace workspace = createWorkspace(slug, "Selection " + slug, slug, AccountType.ORG, owner);
        ensureOwnerMembership(workspace);
        connectActivitySource(workspace, ensureGitLabProvider());
        WorkspaceTestFixtures.selectRepositories(workspace, RepositorySelection.ALL);

        connectedProjects.save(ConnectedProjectFixtures.connected(
                workspace.getId(),
                WorkspaceTestFixtures.sourceId(workspace.getId()),
                slug + "/kept-project",
                projectNativeId));
        workspaceRepository.save(workspace);

        return workspace;
    }

    @Test
    @WithAdminUser
    void shouldAnswerAPurgedWorkspaceAsAnUnknownOneBecauseThePurgeEndedEveryMembership() {
        ProviderUser owner = persistUser("purged-owner");
        Workspace workspace = createWorkspace("purged-space", "Purged", "purged", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        purgeIdle(workspaceLifecycleService, workspace.getWorkspaceSlug());

        ProblemDetail problem = webTestClient
                .patch()
                .uri("/workspaces/{workspaceSlug}/status", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceStatusRequestDTO(Workspace.WorkspaceStatus.ACTIVE))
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
        assertThat(problem.getDetail()).contains("purged-space");
        assertThat(workspaceRepository.findById(workspace.getId()).orElseThrow().getStatus())
                .isEqualTo(Workspace.WorkspaceStatus.PURGED);
    }

    @Test
    @WithAdminUser
    void patchingStatusToPurgedReturnsConflictAndLeavesWorkspaceActive() {
        ProviderUser owner = persistUser("purge-bypass-owner");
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
        ProviderUser owner = persistUser("status-owner");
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
        ProviderUser owner = persistUser("suspended-owner");
        Workspace workspace = createWorkspace("suspended-space", "Suspended", "suspended", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        workspaceLifecycleService.suspendWorkspace(workspace.getWorkspaceSlug());

        ProblemDetail hidden = webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/connections", workspace.getWorkspaceSlug())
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
        ProviderUser mentor = persistUser("mentor");
        ProviderUser owner = persistUser("listing-owner");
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
        ProviderUser owner = persistUser("github-suspended-owner");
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
        ProviderUser owner = persistUser("purge-suspended-owner");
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
        ProviderUser owner = persistUser("feature-owner");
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
        ProviderUser owner = persistUser("feature-roundtrip-owner");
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
        ProviderUser owner = persistUser("feature-partial-owner");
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
        ProviderUser owner = persistUser("feature-disable-owner");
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
        ProviderUser owner = persistUser("trigger-roundtrip-owner");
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

        ProviderUser owner = persistUser("feature-auth-owner");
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
        ProviderUser mentor = persistUser("mentor");
        ProviderUser owner = persistUser("feature-member-owner");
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
        ProviderUser owner = persistUser("feature-list-owner");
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
