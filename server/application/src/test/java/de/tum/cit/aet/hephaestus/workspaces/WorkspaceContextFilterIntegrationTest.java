package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.platform.errors.GlobalControllerAdvice;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceEchoControllers;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextFilter;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceDTO;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.json.JsonMapper;

class WorkspaceContextFilterIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private WorkspaceSlugHistoryRepository workspaceSlugHistoryRepository;

    @Test
    @WithAdminUser
    void workspaceContextIsInjectedForMembers() {
        User owner = persistUser("admin");
        Workspace workspace = createWorkspace("alpha-space", "Alpha", "alpha", AccountType.ORG, owner);
        ensureAdminMembership(workspace);

        WorkspaceEchoControllers.WorkspaceContextSnapshot response = requestContextEcho(workspace.getWorkspaceSlug());

        assertThat(response.contextSlug()).isEqualTo(workspace.getWorkspaceSlug());
        assertThat(response.contextId()).isEqualTo(workspace.getId());
        assertThat(response.roles()).containsExactly("OWNER");
    }

    @Test
    @WithAdminUser
    void invalidSlugReturnsBadRequestProblem() {
        persistUser("admin");

        ProblemDetail problem = webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/context-echo", "INVALID-SLUG")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody();

        assertThat(problem).isNotNull();
        assertThat(problem.getDetail()).contains("The workspace slug is not valid");
        // The spec declares `errors` as a list of messages for each field.
        assertThat(problem.getProperties()).isNotNull();
        assertThat(problem.getProperties().get("errors"))
                .isEqualTo(Map.of(
                        "workspaceSlug",
                        List.of("The workspace path must contain a lowercase slug with at most 64 characters.")));
    }

    @Test
    @WithMentorUser
    void shouldAnswerNotFoundWhenSignedInAccountIsNotAMember() {
        persistUser("mentor");
        User workspaceOwner = persistUser("workspace-owner");
        Workspace workspace = createWorkspace("beta-space", "Beta", "beta", AccountType.ORG, workspaceOwner);

        webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/context-echo", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldAnswerNotFoundWhenSignedInAccountWithoutLinkedIdentityIsNotAMember() {
        Account account = persistAccount("unlinked-visitor");
        Workspace workspace = createWorkspace(
                "unlinked-space", "Unlinked", "unlinked", AccountType.ORG, persistUser("unlinked-owner"));

        ProblemDetail problem = webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/context-echo", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account.getId()))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody();

        assertThat(problem).isNotNull();
        assertThat(problem.getTitle()).isEqualTo("Resource not found");
        assertThat(problem.getDetail()).contains("We could not find the workspace");
    }

    @Test
    void shouldAdmitMemberWhenSignedInAccountHasNoLinkedIdentity() {
        Account account = persistAccount("unlinked-member");
        Workspace workspace = createWorkspace(
                "unlinked-member-space",
                "Unlinked member",
                "unlinkedmember",
                AccountType.ORG,
                persistUser("unlinked-member-owner"));
        workspaceMembershipService.createMembership(
                workspace, Objects.requireNonNull(account.getId()), Membership.WorkspaceRole.MEMBER);

        webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/context-echo", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account.getId()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    @Test
    @WithMentorUser
    void autoSeedDisabledDoesNotGrantAdminToFirstVisitorOfEmptyMembershipWorkspace() {
        // SECURITY (A5): with auto-seed disabled (the production default), the first authenticated
        // visitor of a zero-membership workspace must NOT be silently seeded as ADMIN. A
        // non-member,
        // non-super-admin visitor gets not found, and no membership row is created.
        User visitor = persistUser("mentor");
        User workspaceOwner = persistUser("empty-membership-owner");
        Workspace workspace = createWorkspace("empty-seed", "Empty", "emptyseed", AccountType.ORG, workspaceOwner);
        // createWorkspace seeds an OWNER membership; strip it so the workspace is genuinely
        // zero-membership — the exact org-sync-churn / admin-only-seeded state A5 guards against.
        workspaceMembershipRepository.deleteAll(workspaceMembershipRepository.findByWorkspace_Id(workspace.getId()));
        assertThat(workspaceMembershipRepository.findByWorkspace_Id(workspace.getId()))
                .isEmpty();

        webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/context-echo", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(
                        workspace.getId(), accountId(visitor)))
                .as("auto-seed disabled must not create a membership")
                .isEmpty();
    }

    @Test
    @WithAdminUser
    void instanceSuperAdminWithoutMembershipIsElevatedToAdmin() {
        // An instance super-admin (APP_ADMIN, app_admin authority) reaches ANY workspace as ADMIN
        // even
        // without an explicit membership — the GitLab admin model (WorkspaceContextFilter
        // elevation).
        // Deliberately ADMIN, never OWNER (ownership is member-granted).
        persistUser("admin");
        User workspaceOwner = persistUser("admin-workspace-owner");
        Workspace workspace = createWorkspace("gamma-space", "Gamma", "gamma", AccountType.ORG, workspaceOwner);

        WorkspaceEchoControllers.WorkspaceContextSnapshot response = requestContextEcho(workspace.getWorkspaceSlug());

        assertThat(response.contextSlug()).isEqualTo(workspace.getWorkspaceSlug());
        assertThat(response.roles()).containsExactly("ADMIN");
    }

    @Test
    @WithAdminUser
    void superAdminElevationDoesNotResurrectSuspendedWorkspace() {
        persistUser("admin");
        User owner = persistUser("suspended-elev-owner");
        Workspace workspace = createWorkspace("suspended-elev", "Suspended", "suspendedelev", AccountType.ORG, owner);
        workspace.suspend();
        workspaceRepository.save(workspace);

        webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/context-echo", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void workspaceContextDoesNotLeakBetweenRequests() {
        User owner = persistUser("admin");
        Workspace first = createWorkspace("gamma-space", "Gamma", "gamma", AccountType.ORG, owner);
        Workspace second = createWorkspace("delta-space", "Delta", "delta", AccountType.ORG, owner);

        WorkspaceEchoControllers.WorkspaceContextSnapshot firstResponse = requestContextEcho(first.getWorkspaceSlug());
        WorkspaceEchoControllers.WorkspaceContextSnapshot secondResponse =
                requestContextEcho(second.getWorkspaceSlug());

        assertThat(firstResponse.contextSlug()).isEqualTo(first.getWorkspaceSlug());
        assertThat(secondResponse.contextSlug()).isEqualTo(second.getWorkspaceSlug());
        assertThat(secondResponse.contextSlug()).isNotEqualTo(firstResponse.contextSlug());
    }

    @Test
    @WithAdminUser
    void suspendedWorkspaceBlocksScopedChildRoutes() {
        User owner = persistUser("admin");
        Workspace workspace = createWorkspace("omega-space", "Omega", "omega", AccountType.ORG, owner);
        ensureAdminMembership(workspace);

        workspace.suspend();
        workspaceRepository.save(workspace);

        webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/context-echo", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void suspendedWorkspaceAllowsBaseReadRequests() {
        User owner = persistUser("admin");
        Workspace workspace = createWorkspace("zeta-space", "Zeta", "zeta", AccountType.ORG, owner);
        ensureAdminMembership(workspace);

        workspace.suspend();
        workspaceRepository.save(workspace);

        WorkspaceDTO response = webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.workspaceSlug()).isEqualTo(workspace.getWorkspaceSlug());
    }

    @Test
    void unauthenticatedWorkspaceListIsUnauthorized() {
        webTestClient
                .get()
                .uri("/workspaces")
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        webTestClient
                .get()
                .uri("/workspaces/")
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }

    @Test
    void shouldRejectAnonymousWorkspaceReadsEvenWhenPublicActivityIsEnabled() {
        User owner = persistUser("public-owner");
        Workspace workspace = createWorkspace("public-space", "Public", "public", AccountType.ORG, owner);
        workspace.setPublicActivityEnabled(true);
        workspaceRepository.save(workspace);
        webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/context-echo", workspace.getWorkspaceSlug())
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }

    @Test
    void unauthenticatedAccessToPrivateWorkspaceIsUnauthorized() {
        User owner = persistUser("private-owner");
        Workspace workspace = createWorkspace("private-space", "Private", "private", AccountType.ORG, owner);
        workspace.setPublicActivityEnabled(false);
        workspaceRepository.save(workspace);

        webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/context-echo", workspace.getWorkspaceSlug())
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void oldSlugRespondsWithPermanentRedirect() {
        String oldSlug = Unique.slug("old-space");
        String newSlug = Unique.slug("new-space");
        User owner = persistUser("redirect-owner");
        Workspace workspace = createWorkspace(oldSlug, "Old", "old", AccountType.ORG, owner);
        ensureAdminMembership(workspace);

        WorkspaceSlugHistory history = new WorkspaceSlugHistory();
        history.setWorkspace(workspace);
        history.setOldSlug(oldSlug);
        history.setNewSlug(newSlug);
        history.setChangedAt(Instant.now());
        workspaceSlugHistoryRepository.save(history);

        workspace.setWorkspaceSlug(newSlug);
        workspaceRepository.save(workspace);

        try (var records = LogCapture.ofThisTest(WorkspaceContextFilter.class, Level.DEBUG)) {
            webTestClient
                    .get()
                    .uri("/workspaces/{workspaceSlug}/context-echo?foo=bar", oldSlug)
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isPermanentRedirect()
                    .expectHeader()
                    .valueEquals(HttpHeaders.LOCATION, "/api/workspaces/" + newSlug + "/context-echo?foo=bar")
                    .expectBody()
                    .isEmpty();

            assertNamesOnlyTheWorkspaceId(records.encoded(), workspace, oldSlug);
        }
    }

    @Test
    @WithAdminUser
    void oldSlugRedirectsOnPostPreservingLocation() {
        String oldSlug = Unique.slug("old-space-post");
        String newSlug = Unique.slug("new-space-post");
        User owner = persistUser("redirect-owner-post");
        Workspace workspace = createWorkspace(oldSlug, "Old", "old", AccountType.ORG, owner);
        ensureAdminMembership(workspace);

        WorkspaceSlugHistory history = new WorkspaceSlugHistory();
        history.setWorkspace(workspace);
        history.setOldSlug(oldSlug);
        history.setNewSlug(newSlug);
        history.setChangedAt(Instant.now());
        workspaceSlugHistoryRepository.save(history);

        workspace.setWorkspaceSlug(newSlug);
        workspaceRepository.save(workspace);

        webTestClient
                .post()
                .uri("/workspaces/{workspaceSlug}/context-echo?payload=yes", oldSlug)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"hello\":true}")
                .exchange()
                .expectStatus()
                .isPermanentRedirect()
                .expectHeader()
                .valueEquals(HttpHeaders.LOCATION, "/api/workspaces/" + newSlug + "/context-echo?payload=yes")
                .expectBody()
                .isEmpty();
    }

    @Test
    void shouldRejectAnonymousRequestsBeforeResolvingOldSlugs() {
        String oldSlug = Unique.slug("secret-space");
        String newSlug = Unique.slug("renamed-space");
        User owner = persistUser("redirect-owner-private");
        Workspace workspace = createWorkspace(oldSlug, "Secret", "secret", AccountType.ORG, owner);

        WorkspaceSlugHistory history = new WorkspaceSlugHistory();
        history.setWorkspace(workspace);
        history.setOldSlug(oldSlug);
        history.setNewSlug(newSlug);
        history.setChangedAt(Instant.now());
        workspaceSlugHistoryRepository.save(history);

        workspace.setWorkspaceSlug(newSlug);
        workspaceRepository.save(workspace);

        webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/context-echo", oldSlug)
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }

    @Test
    void shouldRejectAnonymousRequestsWhenRedirectHistoryIsOld() {
        String oldSlug = Unique.slug("old-private");
        String newSlug = Unique.slug("new-private");
        User owner = persistUser("redirect-owner-private");
        Workspace workspace = createWorkspace(oldSlug, "Private", "private", AccountType.ORG, owner);

        WorkspaceSlugHistory history = new WorkspaceSlugHistory();
        history.setWorkspace(workspace);
        history.setOldSlug(oldSlug);
        history.setNewSlug(newSlug);
        history.setChangedAt(Instant.now().minus(365, ChronoUnit.DAYS));
        workspaceSlugHistoryRepository.save(history);

        workspace.setWorkspaceSlug(newSlug);
        workspaceRepository.save(workspace);

        webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/context-echo", oldSlug)
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldNameOnlyTheWorkspaceIdInTheRecordOfAServedRequest() {
        Workspace workspace = workspaceOfTheAdmin("logged-space");

        try (var records = LogCapture.ofThisTest(WorkspaceEchoControllers.class, Level.INFO)) {
            requestContextEcho(workspace.getWorkspaceSlug());

            assertNamesOnlyTheWorkspaceId(records.encoded(), workspace, "admin");
        }
    }

    @Test
    @WithAdminUser
    void shouldNameOnlyTheWorkspaceIdInTheRecordOfAFailedRequest() {
        Workspace workspace = workspaceOfTheAdmin("failing-space");

        try (var records = LogCapture.ofThisTest(GlobalControllerAdvice.class)) {
            webTestClient
                    .post()
                    .uri("/workspaces/{workspaceSlug}/context-echo", workspace.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .contentType(MediaType.TEXT_PLAIN)
                    .bodyValue("request-body-canary")
                    .exchange()
                    .expectStatus()
                    .is5xxServerError()
                    .expectBody(Void.class);

            assertNamesOnlyTheWorkspaceId(records.encoded(), workspace, "request-body-canary");
        }
    }

    /** The operator's record names the workspace. The stranger's answer is the one for a workspace that does not exist. */
    @Test
    @WithMentorUser
    void shouldNameTheWorkspaceIdInTheRecordOfARefusedRequestAndNotInItsAnswer() {
        persistUser("mentor");
        Workspace workspace = createWorkspace(
                "refusing-space", "Refusing title", "refusing", AccountType.ORG, persistUser("refusing-owner"));

        try (var records = LogCapture.ofThisTest(WorkspaceContextFilter.class, Level.DEBUG)) {
            ProblemDetail refused = notFound(workspace.getWorkspaceSlug());

            assertNamesOnlyTheWorkspaceId(records.encoded(), workspace, "refusing-owner");
            ProblemDetail unknown = notFound("no-such-space");
            assertThat(refused.getTitle()).isEqualTo(unknown.getTitle());
            assertThat(refused.getDetail())
                    .isEqualTo(Objects.requireNonNull(unknown.getDetail())
                            .replace("no-such-space", workspace.getWorkspaceSlug()));
            assertThat(Objects.requireNonNull(refused.getProperties())).containsOnlyKeys("requestId");
        }
    }

    private Workspace workspaceOfTheAdmin(String slug) {
        Workspace workspace =
                createWorkspace(slug, "Private title of " + slug, slug, AccountType.ORG, persistUser("admin"));
        ensureAdminMembership(workspace);
        return workspace;
    }

    private ProblemDetail notFound(String slug) {
        return Objects.requireNonNull(webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/context-echo", slug)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody());
    }

    private static void assertNamesOnlyTheWorkspaceId(List<String> records, Workspace workspace, String privateText) {
        assertThat(records).isNotEmpty().allSatisfy(record -> {
            assertThat(JsonMapper.shared()
                            .readTree(record)
                            .at("/context/workspace/id")
                            .asString())
                    .isEqualTo(String.valueOf(workspace.getId()));
            assertThat(record).doesNotContain(workspace.getWorkspaceSlug(), workspace.getDisplayName(), privateText);
        });
    }

    private WorkspaceEchoControllers.WorkspaceContextSnapshot requestContextEcho(String slug) {
        WorkspaceEchoControllers.WorkspaceContextSnapshot response = webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/context-echo", slug)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceEchoControllers.WorkspaceContextSnapshot.class)
                .returnResult()
                .getResponseBody();

        return Objects.requireNonNull(response, "Expected workspace context payload");
    }
}
