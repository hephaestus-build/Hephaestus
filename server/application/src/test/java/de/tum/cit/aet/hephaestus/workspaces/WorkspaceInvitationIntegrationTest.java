package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceJoinLinks.WorkspaceJoinLinkDTO;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class WorkspaceInvitationIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String LINK = "/workspaces/{slug}/members/join-link";
    private static final String JOIN = "/workspace-joins/{slug}";

    @Autowired
    private WebTestClient client;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private WorkspaceQueryService queries;

    @Autowired
    private MembershipRepository memberships;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    private String slug;
    private long workspaceId;
    private long owner;
    private long student;

    @BeforeEach
    void prepareCourse() {
        slug = "design-" + UUID.randomUUID().toString().substring(0, 8);
        owner = Objects.requireNonNull(persistAccount("Ada").getId());
        student = Objects.requireNonNull(persistAccount("Alex").getId());
        client.post()
                .uri("/workspaces/providers/without-source")
                .headers(h -> h.setBearerAuth(auth(owner)))
                .bodyValue(Map.of("workspaceSlug", slug, "displayName", "Design"))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody()
                .jsonPath("$.accountLogin")
                .doesNotExist()
                .jsonPath("$.providerType")
                .doesNotExist();
        var course = workspaces.findByWorkspaceSlug(slug).orElseThrow();
        workspaceId = Objects.requireNonNull(course.getId());
        assertThat(course.getAccountLogin()).isNull();
        assertThat(course.getAccountType()).isNull();
        assertThat(memberships.findStandingRole(workspaceId, owner)).contains(WorkspaceRole.OWNER);
    }

    @Test
    void shouldRequireTheRightLinkAndAnExplicitJoinWithoutChangingExistingRoles() {
        String token = replace();
        open(slug, token, student, true)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.displayName")
                .isEqualTo("Design");
        assertThat(memberships.findByWorkspace_IdAndId_AccountId(workspaceId, student))
                .isEmpty();
        var other = workspaces.save(Workspace.create("other-" + slug, "Another course", null, null));
        open(other.getWorkspaceSlug(), token, student, false).expectStatus().isNotFound();
        open(slug, "x".repeat(43), student, false).expectStatus().isNotFound();
        open(slug, "x".repeat(44), student, false).expectStatus().isNotFound();
        open(slug, token, student, false).expectStatus().isOk();
        open(slug, token, student, false).expectStatus().isOk();
        open(slug, token, owner, false).expectStatus().isOk();
        assertThat(workspaceMembershipService
                        .getMembership(workspaceId, student)
                        .getRole())
                .isEqualTo(WorkspaceRole.MEMBER);
        assertThat(workspaceMembershipService.getMembership(workspaceId, owner).getRole())
                .isEqualTo(WorkspaceRole.OWNER);
        client.get()
                .uri(LINK, slug)
                .headers(h -> h.setBearerAuth(auth(student)))
                .exchange()
                .expectStatus()
                .isForbidden();
    }

    @Test
    void shouldLetALeaverReturnButRequireANewLinkAfterRemoval() {
        String token = replace();
        open(slug, token, student, false).expectStatus().isOk();
        client.delete()
                .uri("/workspaces/{slug}/members/me", slug)
                .headers(h -> h.setBearerAuth(auth(student)))
                .exchange()
                .expectStatus()
                .isNoContent();
        open(slug, token, student, false).expectStatus().isOk();
        client.delete()
                .uri("/workspaces/{slug}/members/{id}", slug, student)
                .headers(h -> h.setBearerAuth(auth(owner)))
                .exchange()
                .expectStatus()
                .isNoContent();
        open(slug, token, student, true).expectStatus().isNotFound();
        open(slug, token, student, false).expectStatus().isNotFound();
        open(slug, token, owner, true).expectStatus().isNotFound();
        String fresh = replace();
        open(slug, token, student, false).expectStatus().isNotFound();
        open(slug, fresh, student, false).expectStatus().isOk();
    }

    @Test
    void shouldRefuseRevokedAndExpiredLinks() {
        client.delete()
                .uri(LINK, slug)
                .headers(h -> h.setBearerAuth(auth(owner)))
                .exchange()
                .expectStatus()
                .isNotFound();
        String token = replace();
        client.delete()
                .uri(LINK, slug)
                .headers(h -> h.setBearerAuth(auth(owner)))
                .exchange()
                .expectStatus()
                .isNoContent();
        open(slug, token, student, false).expectStatus().isNotFound();
        String expired = replace();
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE workspace_join_link SET created_at=now()-interval '31 days', expires_at=now()-interval"
                                + " '1 day' WHERE workspace_id=?",
                        workspaceId);
        open(slug, expired, student, false).expectStatus().isNotFound();
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "POST", "DELETE"})
    void shouldRefuseLinkAccessThatWaitedForTheAdminsRemoval(String method) throws Exception {
        replace();
        workspaceMembershipService.createMembership(
                workspaces.findById(workspaceId).orElseThrow(), student, WorkspaceRole.ADMIN);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var response = Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
                assertThat(workspaces.findByIdForUpdate(workspaceId)).isPresent();
                int holder = Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                var waiting = executor.submit(() -> client.method(HttpMethod.valueOf(method))
                        .uri(LINK, slug)
                        .headers(headers -> headers.setBearerAuth(auth(student)))
                        .exchange()
                        .returnResult(Void.class)
                        .getStatus()
                        .value());
                Awaitility.await()
                        .atMost(20, TimeUnit.SECONDS)
                        .until(() -> Boolean.TRUE.equals(jdbc.queryForObject(
                                "SELECT EXISTS (SELECT FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                                Boolean.class,
                                holder)));
                assertThat(memberships.endAgain(workspaceId, student, "PROVIDER", Instant.now()))
                        .isOne();
                return waiting;
            }));
            assertThat(response.get(20, TimeUnit.SECONDS)).isEqualTo(403);
        }
    }

    @Test
    void shouldStopInvitationsWhenTheOrganizationConnectsItsRoster() {
        var organization = workspaces.save(Workspace.create("org-" + slug, "Course", slug, AccountType.ORG));
        workspaceMembershipService.createMembership(organization, owner, WorkspaceRole.OWNER);
        String target = organization.getWorkspaceSlug();
        String token = replace(target);
        open(target, token, student, true).expectStatus().isOk();
        open(slug, token, student, false).expectStatus().isNotFound();
        connectActivitySource(organization, ensureGitHubProvider());
        var connected = workspaces.findById(organization.getId()).orElseThrow();
        long roster = WorkspaceTestFixtures.sourceId(organization.getId());
        assertThat(queries.createdWorkspace(organization.getId()).hasRoster()).isFalse();
        open(target, token, student, false).expectStatus().isOk();
        assertThat(workspaceMembershipService
                        .getMembership(organization.getId(), student)
                        .getRole())
                .isEqualTo(WorkspaceRole.MEMBER);
        token = replace(target);
        connected.setMembershipConnectionId(roster);
        workspaces.saveAndFlush(connected);
        connectActivitySource(organization, ensureGitLabProvider());
        assertThat(queries.createdWorkspace(organization.getId()).hasRoster()).isTrue();
        client.get()
                .uri(LINK, target)
                .headers(h -> h.setBearerAuth(auth(owner)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.available")
                .isEqualTo(false);
        client.post()
                .uri(LINK, target)
                .headers(h -> h.setBearerAuth(auth(owner)))
                .exchange()
                .expectStatus()
                .isNotFound();
        open(target, token, student, false).expectStatus().isNotFound();
    }

    private String replace() {
        return replace(slug);
    }

    private String replace(String target) {
        var link = client.post()
                .uri(LINK, target)
                .headers(h -> h.setBearerAuth(auth(owner)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceJoinLinkDTO.class)
                .returnResult()
                .getResponseBody();
        return Objects.requireNonNull(Objects.requireNonNull(link).token());
    }

    private WebTestClient.ResponseSpec open(String target, String token, long account, boolean preview) {
        return client.post()
                .uri(preview ? JOIN + "/preview" : JOIN, target)
                .headers(h -> h.setBearerAuth(auth(account)))
                .bodyValue(Map.of("token", token))
                .exchange();
    }

    private static String auth(long account) {
        return "mock-jwt-member-" + account;
    }
}
