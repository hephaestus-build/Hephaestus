package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;

import com.jayway.jsonpath.JsonPath;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OpenWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.Team;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.TeamRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.membership.TeamMembership;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.People;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.TogetherCalls;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalSessionOperations;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.RunCallFixtures;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.ToolRows;
import de.tum.cit.aet.hephaestus.testconfig.ToolRows.Tool;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.reactive.server.StatusAssertions;
import org.springframework.test.web.reactive.server.WebTestClient;

// Overlapping members and identical account logins distinguish tenancy from authentication and organization filters.
class CrossTenantIsolationIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private PracticeModelTestFixtures modelFixtures;

    private static final String SHARED_LOGIN = "shared-org";

    private static final String THREAD_TS = "1700000000.000001";

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private OpenWork openWork;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ItemPlans plans;

    @Autowired
    private TogetherCalls together;

    @Autowired
    private FindingRepository findings;

    @MockitoBean
    private PersonalSessionOperations sessions;

    @Autowired
    private TeamRepository teamRepository;

    @Autowired
    private TeamMembershipRepository teamMembershipRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    private ProviderUser overlapUser;
    private ProviderUser bobOnlyB;

    private Workspace workspaceA;
    private Workspace workspaceB;
    private Workspace outsiderWorkspace;

    private TenantData tenantA;
    private TenantData tenantB;

    private record TenantData(String practiceSlug, UUID practiceCheckId, UUID feedbackId, UUID turnId) {}

    @BeforeEach
    void provisionTwoTenants() {
        overlapUser = persistUser("mentor");

        ProviderUser ownerA = persistUser("owner-a");
        workspaceA = createWorkspace("tenant-a", "Tenant A", SHARED_LOGIN, AccountType.ORG, ownerA);
        ensureMembership(workspaceA, overlapUser, WorkspaceRole.ADMIN);
        ProviderUser aliceOnlyA = persistUser("alice-only-a");
        ensureMembership(workspaceA, aliceOnlyA, WorkspaceRole.MEMBER);

        ProviderUser ownerB = persistUser("owner-b");
        workspaceB = createWorkspace("tenant-b", "Tenant B", SHARED_LOGIN, AccountType.ORG, ownerB);
        ensureMembership(workspaceB, overlapUser, WorkspaceRole.ADMIN);
        bobOnlyB = persistUser("bob-only-b");
        ensureMembership(workspaceB, bobOnlyB, WorkspaceRole.MEMBER);

        ProviderUser ownerC = persistUser("owner-c");
        outsiderWorkspace = createWorkspace("tenant-c", "Tenant C", "org-c", AccountType.ORG, ownerC);

        tenantA = seed(workspaceA);
        tenantB = seed(workspaceB);
    }

    private TenantData seed(Workspace ws) {
        String slug = "practice-" + ws.getWorkspaceSlug();
        // A thread has no repository that could refuse the person their own feedback.
        var work = modelFixtures.work(ws, slug, thread(ws));
        var author = accountId(overlapUser);
        String words = "Feedback in " + ws.getWorkspaceSlug();
        var check = modelFixtures.checkWithProblem(work, author, words, words);
        // A read needs the record of whose words the capture copied. This one copied nobody's.
        WorkspaceTestFixtures.inWorkspace(
                jdbc, ws.getId(), scope -> scope.update("""
                UPDATE review_item SET detail=jsonb_build_object('custody', jsonb_build_object('complete', true,
                    'refused', false, 'repositoryIds', '[]'::jsonb, 'sourceJobIds', '[]'::jsonb))
                WHERE workspace_id=? AND review_id=?
                """, ws.getId(), check.getReviewId()));
        var finding = findings.findSeen(check.getWorkspaceId(), List.of(check.getId()))
                .getFirst();
        var entry = new EntryKey(finding.requireProblemId(), People.person(author), Place.PRIVATE);
        plans.reviewCompleted(
                check.getWorkspaceId(),
                check.getItemId(),
                "review:" + check.getReviewId(),
                Objects.requireNonNull(check.getRevision()),
                List.of(ItemPlans.ProblemUpdate.found(entry.problem(), entry.person(), true, false, words, List.of())));
        data.answer(check.getWorkspaceId(), author, check.getItemId(), entry, words, together, sessions);
        return new TenantData(slug, check.getId(), finding.getId(), UUID.randomUUID());
    }

    /** A private answer needs work that its tool still shows: a stored thread in a channel that agreed. */
    private ItemRef thread(Workspace ws) {
        long id = ws.getId();
        long author = accountId(overlapUser);
        String team = "T" + id;
        var connection = SlackThreadTestSupport.connect(connections, id, team)
                .connection()
                .connectionId();
        var slack = new SlackThreadTestSupport(jdbc, connection);
        slack.seedChannel(id, team, "C1", "ACTIVE");
        var thread = slack.seedThread(id, "C1", THREAD_TS, THREAD_TS, 1, "{" + author + "}");
        slack.seedMessage(id, team, "C1", THREAD_TS, THREAD_TS, "We return cups to the shelf.");
        jdbc.update("UPDATE slack.message SET author_account_id=? WHERE workspace_id=?", author, id);
        return thread;
    }

    private Organization linkSyncedOrg(Workspace ws, IdentityProvider provider) {
        Organization org = storeOrganization(SHARED_LOGIN, 800_000L + ws.getId(), provider);
        workspaceRepository.save(ws);
        WorkspaceTestFixtures.linkOrganization(ws, org.getId());
        return org;
    }

    private Organization storeOrganization(String login, long nativeId, IdentityProvider provider) {
        Organization org = new Organization();
        org.setNativeId(nativeId);
        org.setLogin(login);
        org.setHtmlUrl("https://example.com/" + login);
        org.setServerId(Objects.requireNonNull(provider.getId()));
        return organizationRepository.save(org);
    }

    private Team seedTeam(String name, long nativeId, Organization organization) {
        Team team = new Team();
        team.setNativeId(nativeId);
        team.setName(name);
        team.setSlug(name);
        team.setOrganization(organization);
        team.setHtmlUrl("https://example.com/teams/" + name);
        team.setPrivacy(Team.Privacy.VISIBLE);
        team.setServerId(organization.getServerId());
        return teamRepository.save(team);
    }

    @Nested
    @DisplayName("Practices catalog")
    class Practices {

        @Test
        @WithMentorUser
        void listReturnsOnlyOwnWorkspacePractices() {
            webTestClient
                    .get()
                    .uri("/workspaces/{slug}/practices", workspaceA.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.length()")
                    .isEqualTo(1)
                    .jsonPath("$[0].slug")
                    .isEqualTo(tenantA.practiceSlug());
        }

        @Test
        @WithMentorUser
        void detailIsScopedToWorkspace() {
            expectDetailStatus("/practices/{key}", tenantA.practiceSlug())
                    .isOk()
                    .expectBody(Void.class);
            expectDetailStatus("/practices/{key}", tenantB.practiceSlug())
                    .isNotFound()
                    .expectBody(Void.class);
        }
    }

    @Nested
    @DisplayName("Steps of a review")
    class ReviewSteps {

        @Test
        @WithMentorUser
        void shouldNotKnowTheReviewOrTheStepOfTheOtherWorkspace() {
            // The tool lets the person open all work, so only the workspace check can refuse.
            doReturn(true)
                    .when(AopTestUtils.<OpenWork>getUltimateTargetObject(openWork))
                    .opens(anyLong(), any(), anyLong());
            // The steps of a personal review show to nobody, so these reviews are for staff.
            // A thread has no repository that could refuse the reader first.
            var workA = modelFixtures.work(workspaceA, "steps-a", "slack.thread", 2L, ReviewAudience.OPERATIONAL);
            var workB = modelFixtures.work(workspaceB, "steps-b", "slack.thread", 2L, ReviewAudience.OPERATIONAL);
            UUID reviewA = workA.review().getId();
            UUID reviewB = workB.review().getId();
            UUID callA = call(workA);
            UUID callB = call(workB);
            String calls = "/evaluation/traces/reviews/{key}/calls";
            String foreign = "/evaluation/traces/reviews/" + reviewB + "/calls/{key}";
            String own = "/evaluation/traces/reviews/" + reviewA + "/calls/{key}";

            expectDetailStatus(calls, reviewA).isOk().expectBody(Void.class);
            expectDetailStatus(own, callA).isOk().expectBody(Void.class);
            expectDetailStatus(calls, reviewB).isNotFound().expectBody(Void.class);
            expectDetailStatus(foreign, callB).isNotFound().expectBody(Void.class);
            expectDetailStatus(own, callB).isNotFound().expectBody(Void.class);
        }

        private UUID call(PracticeModelTestFixtures.Work work) {
            return RunCallFixtures.answered(
                    work.review().getWorkspaceId(), work.review().getId(), "judge");
        }
    }

    @Nested
    @DisplayName("Run history")
    class Runs {
        private record Run(UUID id, UUID target, String step) {}

        @Test
        @WithMentorUser
        void shouldListOnlyThisWorkspacesRunsAndRefuseForeignReferences() {
            // The tool lets the person open all work, so only the workspace check can refuse.
            doReturn(true)
                    .when(AopTestUtils.<OpenWork>getUltimateTargetObject(openWork))
                    .opens(anyLong(), any(), anyLong());
            var a = recordRun(workspaceA, tenantA);
            var b = recordRun(workspaceB, tenantB);
            webTestClient
                    .get()
                    .uri("/workspaces/{slug}/runs", workspaceA.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.totalElements")
                    .isEqualTo(2)
                    .jsonPath("$.content.length()")
                    .isEqualTo(2)
                    .jsonPath("$.content[0].kind")
                    .isEqualTo("personal")
                    .jsonPath("$.content[0].run")
                    .isEqualTo(tenantA.turnId().toString())
                    .jsonPath("$.content[0].accountId")
                    .doesNotExist()
                    .jsonPath("$.content[0].reason")
                    .doesNotExist()
                    .jsonPath("$.content[1].run")
                    .isEqualTo(a.id().toString());

            // The run has steps, but its copy of the work is gone. Only a reader of the run can learn that, and the
            // answer is the same for a step or a target of another workspace.
            for (var detail : List.of(
                    "steps/" + a.step(), "steps/" + b.step(), "evidence/" + a.target(), "evidence/" + b.target()))
                expectDetailStatus("/runs/{key}/" + detail, a.id())
                        .isOk()
                        .expectBody()
                        .jsonPath("$.state")
                        .isEqualTo("deleted")
                        .jsonPath("$.value")
                        .doesNotExist();
            expectDetailStatus("/runs/{key}/events", b.id()).isNotFound();
            expectDetailStatus("/runs/{key}/steps/" + b.step(), b.id()).isNotFound();
            expectDetailStatus("/runs/{key}/evidence/" + b.target(), b.id()).isNotFound();
        }

        private Run recordRun(Workspace workspace, TenantData tenant) {
            var ws = workspace.getId();
            var work = modelFixtures.work(workspace, "check-" + ws, "slack.thread", 2L, ReviewAudience.OPERATIONAL);
            var review = work.review().getId();
            var run = new Run(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    UUID.randomUUID().toString().replace("-", "").repeat(2));
            WorkspaceTestFixtures.inWorkspace(jdbc, ws, scope -> {
                scope.update("""
                    INSERT INTO review_assignment(workspace_id,review_id,run_id,workflow_version,dependencies,
                        queued_at,last_position) VALUES (?,?,?,'{}','[]',now()-interval '1 minute',1)
                    """, ws, review, run.id());
                scope.update("""
                    INSERT INTO run_event(workspace_id,run_id,position,digest,event)
                    VALUES (?,?,1,?,jsonb_build_object('kind','progress','progress',jsonb_build_object(
                        'detail',jsonb_build_object('id',cast(? as text),'digest',cast(? as text)))))
                    """, ws, run.id(), run.step(), run.step(), run.step());
                scope.update(
                        """
                        INSERT INTO review_target(id,workspace_id,review_id,run_id,practice_version_id,practice_id,
                            item_id,closed_at,closure_digest,closure)
                        VALUES (?,?,?,?,?,?,?,now(),?,'{"kind":"unchecked"}')
                        """,
                        run.target(),
                        ws,
                        review,
                        run.id(),
                        work.practice().getCurrentVersion().getId(),
                        work.practice().getId(),
                        work.item().getId(),
                        run.step());
                scope.update("""
                    INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,model_kind,
                        started_at,occurred_at,runtime_attempt)
                    VALUES (?,?,'RUNTIME_SESSION','CONVERSATION_TURN',?,'CHAT',now(),now(),'{"role":"personal"}')
                    """, UUID.randomUUID(), ws, tenant.turnId());
            });
            return run;
        }
    }

    @Nested
    @DisplayName("Problems")
    class Checks {

        @Test
        @WithMentorUser
        void listReturnsOnlyOwnWorkspaceChecks() {
            webTestClient
                    .get()
                    .uri("/workspaces/{slug}/practices/checks", workspaceA.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.content.length()")
                    .isEqualTo(1)
                    .jsonPath("$.content[0].id")
                    .isEqualTo(tenantA.practiceCheckId().toString());
        }

        @Test
        @WithMentorUser
        void detailIsScopedToWorkspace() {
            expectDetailStatus("/practices/checks/{key}", tenantA.practiceCheckId())
                    .isOk()
                    .expectBody(Void.class);
            expectDetailStatus("/practices/checks/{key}", tenantB.practiceCheckId())
                    .isNotFound()
                    .expectBody(Void.class);
        }

        @Test
        @WithMentorUser
        void adviceOnTheDetailReadComesOnlyFromThisWorkspace() {

            webTestClient
                    .get()
                    .uri(
                            "/workspaces/{slug}/practices/checks/{key}",
                            workspaceA.getWorkspaceSlug(),
                            tenantA.practiceCheckId())
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.feedback[*].id")
                    .value(ids -> assertThat(ids)
                            .asInstanceOf(InstanceOfAssertFactories.LIST)
                            .contains(tenantA.feedbackId().toString())
                            .doesNotContain(tenantB.feedbackId().toString()));
        }
    }

    @Nested
    @DisplayName("Feedback reactions")
    class FeedbackResponses {

        @Test
        @WithMentorUser
        void reactionsAreScopedToWorkspace() {
            expectDetailStatus("/practices/feedback/{key}/response", tenantA.feedbackId())
                    .isOk();
            expectDetailStatus("/practices/feedback/{key}/response", tenantB.feedbackId())
                    .isNotFound()
                    .expectBody(Void.class);
        }
    }

    @Nested
    @DisplayName("Member activity")
    class MemberActivity {
        @BeforeEach
        void connectActivitySource() {
            CrossTenantIsolationIntegrationTest.this.connectActivitySource(workspaceA, ensureGitHubProvider());
        }

        @Test
        void shouldReadTheOverviewOnlyInTheCallersWorkspace() {
            CrossTenantIsolationIntegrationTest.this.connectActivitySource(workspaceB, ensureGitHubProvider());
            String token = "mock-jwt-member-" + accountId(bobOnlyB);
            webTestClient
                    .get()
                    .uri(
                            "/workspaces/{slug}/work/overview?from=2026-12-01&to=2026-12-08",
                            workspaceB.getWorkspaceSlug())
                    .headers(headers -> headers.setBearerAuth(token))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody(Void.class);
            webTestClient
                    .get()
                    .uri(
                            "/workspaces/{slug}/work/overview?from=2026-12-01&to=2026-12-08",
                            workspaceA.getWorkspaceSlug())
                    .headers(headers -> headers.setBearerAuth(token))
                    .exchange()
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }
    }

    @Nested
    @DisplayName("Teams")
    class Teams {
        @BeforeEach
        void connectTeamSource() {
            connectActivitySource(workspaceA, ensureGitHubProvider());
        }

        @Test
        @WithMentorUser
        void shouldShowNeitherTeamsNorPeopleOfTheOtherWorkspace() {
            connectActivitySource(workspaceB, ensureGitHubProvider());
            Organization own = linkSyncedOrg(workspaceA, ensureGitHubProvider());
            Organization foreign = storeOrganization("elsewhere", 800_999L, ensureGitHubProvider());
            Team ownTeam = seedTeam("own-team", 900_600L, own);
            Team foreignTeam = seedTeam("foreign-team", 900_601L, foreign);
            teamMembershipRepository.save(new TeamMembership(foreignTeam, bobOnlyB, TeamMembership.Role.MEMBER));

            webTestClient
                    .get()
                    .uri("/workspaces/{slug}/work/github/teams", workspaceA.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$[?(@.id=='" + ownTeam.getId() + "')]")
                    .exists()
                    .jsonPath("$.length()")
                    .isEqualTo(1);
            webTestClient
                    .get()
                    .uri("/workspaces/{slug}/people", workspaceA.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.content[?(@.key=='member." + accountId(overlapUser) + "')]")
                    .exists()
                    .jsonPath("$.content[?(@.key=='member." + accountId(bobOnlyB) + "')]")
                    .doesNotExist();
            expectDetailStatus("/people/{key}", "member." + accountId(overlapUser))
                    .isOk()
                    .expectBody(Void.class);
            expectDetailStatus("/people/{key}", "member." + accountId(bobOnlyB))
                    .isNotFound()
                    .expectBody(Void.class);
            expectDetailStatus(
                            "/work/github/teams/{key}/members", ownTeam.getId().toString())
                    .isOk()
                    .expectBody(Void.class);
            expectDetailStatus(
                            "/work/github/teams/{key}/members",
                            foreignTeam.getId().toString())
                    .isNotFound()
                    .expectBody(Void.class);
            expectDetailStatus(
                            "/work/gitlab/groups/{key}/members",
                            foreignTeam.getId().toString())
                    .isNotFound()
                    .expectBody(Void.class);
        }

        @Test
        @WithMentorUser
        void shouldNameOnlyTheTeamsOfTheWorkspaceAmongTheMembershipsOfAPerson() {
            Organization own = linkSyncedOrg(workspaceA, ensureGitHubProvider());
            Organization foreign = storeOrganization("elsewhere", 800_999L, ensureGitHubProvider());
            Team ownTeam = seedTeam("own-team", 900_400L, own);
            Team foreignTeam = seedTeam("foreign-team", 900_401L, foreign);
            teamMembershipRepository.save(new TeamMembership(ownTeam, overlapUser, TeamMembership.Role.MEMBER));
            teamMembershipRepository.save(new TeamMembership(foreignTeam, overlapUser, TeamMembership.Role.MEMBER));

            webTestClient
                    .get()
                    .uri("/workspaces/{slug}/work/github/memberships?person=me", workspaceA.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$[*].teams[*].id")
                    .isEqualTo(ownTeam.getId().toString());
        }

        @Test
        @WithAdminUser
        void visibilityWriteIsScopedToWorkspaceProvider() {
            ensureAdminMembership(workspaceA);
            Organization own = linkSyncedOrg(workspaceA, ensureGitHubProvider());
            Organization foreign = storeOrganization("elsewhere", 800_999L, ensureGitHubProvider());
            Team ownTeam = seedTeam("own-team", 900_300L, own);
            Team foreignTeam = seedTeam("foreign-team", 900_301L, foreign);

            expectVisibilityWriteStatus(ownTeam.getId()).isNoContent().expectBody(Void.class);
            expectVisibilityWriteStatus(foreignTeam.getId()).isNotFound().expectBody(Void.class);
        }
    }

    @Nested
    @DisplayName("Work")
    class Work {
        private static final String PERIOD = "from=2026-12-14&to=2026-12-28";

        private static final String CHANGES = "type=github.pull_request";

        /** Both workspaces import from one provider, and the reader can open the repository of each. */
        @BeforeEach
        void importWorkOfBothWorkspaces() {
            importWork(workspaceA, overlapUser, overlapUser);
            importWork(workspaceB, bobOnlyB, overlapUser, bobOnlyB, overlapUser);
        }

        @Test
        void shouldShowAndCountOnlyTheWorkOfTheWorkspaceToAReaderOfBoth() {
            long reader = signedIn(overlapUser);
            showsOnly(workspaceA, reader, "tenant-a 1");
            showsOnly(workspaceB, reader, "tenant-b 1", "tenant-b 2", "tenant-b 3");
        }

        @Test
        void shouldAnswerNotFoundToAReaderWhoIsAMemberOfTheOtherWorkspaceOnly() {
            long bob = signedIn(bobOnlyB);
            for (String read : List.of("/items?" + CHANGES, "/counts?" + CHANGES, "/overview?" + PERIOD)) {
                work(workspaceB, bob, read).isOk().expectBody(Void.class);
                work(workspaceA, bob, read).isNotFound().expectBody(Void.class);
            }
        }

        private void showsOnly(Workspace workspace, long reader, String... titles) {
            for (String filter : List.of("", "of=activity&" + PERIOD + "&")) {
                assertThat(find(workspace, reader, "/items?" + filter + CHANGES, "$.content[*].reference.title"))
                        .asInstanceOf(InstanceOfAssertFactories.LIST)
                        .containsExactlyInAnyOrder((Object[]) titles);
                assertThat(find(workspace, reader, "/counts?" + filter + CHANGES, "$.total.count"))
                        .isEqualTo(titles.length);
            }
            assertThat(find(workspace, reader, "/github/pull-requests", "$.content[*].work.reference.title"))
                    .asInstanceOf(InstanceOfAssertFactories.LIST)
                    .containsExactlyInAnyOrder((Object[]) titles);
            assertThat(find(workspace, reader, "/github/insights?" + PERIOD, "$.pullRequests.count"))
                    .isEqualTo(titles.length);
            var other = workspace.equals(workspaceA) ? workspaceB : workspaceA;
            var id = find(workspace, reader, "/github/pull-requests", "$.content[0].work.id");
            var repository = find(workspace, reader, "/github/pull-requests", "$.content[0].repositoryId");
            for (var path : List.of("/github/pull-requests/" + id, "/github/repositories/" + repository + "/access")) {
                work(workspace, reader, path).isOk().expectBody(Void.class);
                work(other, reader, path).isNotFound().expectBody(Void.class);
            }
            String overview = "/overview?" + PERIOD;
            assertThat(find(workspace, reader, overview, "$.items.content[*].reference.title"))
                    .asInstanceOf(InstanceOfAssertFactories.LIST)
                    .containsExactlyInAnyOrder((Object[]) titles);
            assertThat(find(
                            workspace,
                            reader,
                            overview,
                            "$.tools[*].counts[?(@.activity == 'PULL_REQUEST_OPENED')].total"))
                    .asInstanceOf(InstanceOfAssertFactories.LIST)
                    .containsExactly(titles.length);
            assertThat(find(workspace, reader, overview, "$.tools[*].open[?(@.type == 'github.pull_request')].total"))
                    .asInstanceOf(InstanceOfAssertFactories.LIST)
                    .containsExactly(titles.length);
        }

        private Object find(Workspace workspace, long reader, String read, String path) {
            return JsonPath.read(
                    Objects.requireNonNull(work(workspace, reader, read)
                            .isOk()
                            .expectBody(String.class)
                            .returnResult()
                            .getResponseBody()),
                    path);
        }

        private StatusAssertions work(Workspace workspace, long reader, String read) {
            return webTestClient
                    .get()
                    .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/work" + read)
                    .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + reader))
                    .exchange()
                    .expectStatus();
        }

        /** Imports one repository, which {@code reader} and the overlapping person can open, with work of each author. */
        private void importWork(Workspace workspace, ProviderUser reader, ProviderUser... authors) {
            var rows = new ToolRows(jdbc);
            long id = Objects.requireNonNull(workspace.getId());
            long connection = WorkFixtures.active(id, new ItemKind(ItemKind.GITHUB_REPOSITORY));
            WorkFixtures.registerServer(id, connection);
            var repository = StoredWorkFixtures.place(
                    jdbc,
                    ensureGitHubProvider(),
                    SHARED_LOGIN + "/" + workspace.getWorkspaceSlug(),
                    890_000L + id,
                    "PRIVATE");
            rows.connect(
                    Tool.GITHUB,
                    id,
                    connection,
                    repository.id(),
                    Stream.of(reader, overlapUser).distinct().toArray(ProviderUser[]::new));
            for (int number = 1; number <= authors.length; number++) {
                StoredWorkFixtures.work(
                                jdbc,
                                repository,
                                true,
                                number,
                                workspace.getWorkspaceSlug() + " " + number,
                                null,
                                authors[number - 1].getId(),
                                Instant.parse("2026-12-22T09:00:00Z"))
                        .select(id, connection);
            }
        }

        /** An account from an import opens nothing until its person signs in. */
        private long signedIn(ProviderUser user) {
            var account = accountRepository.findById(accountId(user)).orElseThrow();
            if (account.getStatus() == Account.Status.UNCLAIMED) account.claim();
            return Objects.requireNonNull(
                    accountRepository.saveAndFlush(account).getId());
        }
    }

    @Nested
    @DisplayName("Access-control boundaries")
    class AccessControl {

        @Test
        @WithMentorUser
        void shouldAnswerNotFoundWhenNonMemberCallsScopedEndpoint() {
            webTestClient
                    .get()
                    .uri("/workspaces/{slug}/practices/checks", outsiderWorkspace.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }

        @Test
        @WithMentorUser
        void workspaceMembershipDoesNotGrantInstanceAdminListing() {
            webTestClient
                    .get()
                    .uri("/admin/workspaces")
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
        }
    }

    private StatusAssertions expectDetailStatus(String suffix, Object key) {
        return webTestClient
                .get()
                .uri("/workspaces/{slug}" + suffix, workspaceA.getWorkspaceSlug(), key)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus();
    }

    private StatusAssertions expectVisibilityWriteStatus(Long teamId) {
        return webTestClient
                .patch()
                .uri("/workspaces/{slug}/work/github/teams/{id}", workspaceA.getWorkspaceSlug(), teamId)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("hidden", true))
                .exchange()
                .expectStatus();
    }
}
