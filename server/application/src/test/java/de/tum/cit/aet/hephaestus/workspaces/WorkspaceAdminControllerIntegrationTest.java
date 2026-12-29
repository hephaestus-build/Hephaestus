package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.sync.SyncJob;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRepository;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobStatus;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.dto.AdminWorkspaceViewDTO;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

@Tag("integration")
class WorkspaceAdminControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @BeforeEach
    void setUpAdminIdentity() {
        persistUser("admin");
    }

    private static final String ADMIN_TOKEN = "mock-jwt-token-for-admin-user";
    private static final String MENTOR_TOKEN = "mock-jwt-token-for-mentor-user";
    private static final String MEMBER_TOKEN = "mock-jwt-token-for-test-user";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionProblemService connectionProblems;

    @Autowired
    private SyncJobRepository syncJobs;

    @Autowired
    private WorkspaceRepository workspaceRows;

    @Autowired
    private WorkspaceAdminService workspaces;

    @Autowired
    private SqlStatementCounter statements;

    @Autowired
    private SqlRequestTrace requests;

    @Autowired
    private QueryPlans plans;

    @Test
    void adminListsWorkspacesWithMetadataOnly() {
        User owner = persistUser("acme-owner");
        Workspace ws = createWorkspace("acme-space", "Acme", "acme", AccountType.ORG, owner);
        ensureMembership(ws, owner, WorkspaceRole.OWNER);
        jdbcTemplate.update("UPDATE account SET status = 'ACTIVE' WHERE id = ?", accountId(owner));
        for (int member = 1; member < 5; member++) {
            ensureMembership(ws, persistUser("acme-member-" + member), WorkspaceRole.MEMBER);
        }

        List<AdminWorkspaceViewDTO> body = webTestClient
                .get()
                .uri("/admin/workspaces")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(AdminWorkspaceViewDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(body).isNotNull();
        AdminWorkspaceViewDTO acme = body.stream()
                .filter(w -> ws.getWorkspaceSlug().equals(w.workspaceSlug()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("seeded workspace not in the admin overview"));
        assertThat(acme.displayName()).isEqualTo("Acme");
        assertThat(acme.ownerLogin()).isEqualTo(owner.getName());
        assertThat(acme.memberCount()).isEqualTo(5);
        assertThat(acme.status()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    @Test
    void shouldReadOnlyTheSelectedTeamWorkspaceFromInstanceAdministration() {
        Workspace selected = ownedWorkspace("selected");
        Workspace other = ownedWorkspace("other");
        WorkspaceTestFixtures.connectGitLab(connections, other, "https://gitlab.example.com");

        webTestClient
                .get()
                .uri("/admin/workspaces/{id}", selected.getId())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.workspace.id")
                .isEqualTo(selected.getId())
                .jsonPath("$.workspace.ownerLogin")
                .isNotEmpty()
                .jsonPath("$.usage.workspaceSlug")
                .isEqualTo(selected.getWorkspaceSlug())
                .jsonPath("$.integrations")
                .isEmpty()
                .jsonPath("$.feedback")
                .doesNotExist()
                .jsonPath("$.reviews")
                .doesNotExist()
                .jsonPath("$.work")
                .doesNotExist();
    }

    @Test
    void shouldKeepInstanceReadsWithTheOperator() {
        Workspace workspace = ownedWorkspace("refused-instance-detail");
        ensureMembership(workspace, persistUser("mentor"), WorkspaceRole.ADMIN);
        ensureMembership(workspace, persistUser("testuser"), WorkspaceRole.MEMBER);
        for (String path : List.of(
                "/admin/overview/activity",
                "/admin/overview/operations",
                "/admin/overview",
                "/admin/workspaces",
                "/admin/workspaces/health",
                "/admin/workspaces/" + workspace.getId(),
                "/admin/workspaces/" + workspace.getId() + "/usage",
                "/admin/research-disclosures/availability",
                "/admin/github-installations",
                "/admin/users",
                "/admin/person-data/providers",
                "/admin/failed-events",
                "/admin/provider-resource-cleanup",
                "/admin/audit",
                "/admin/llm/usage",
                "/admin/login-providers",
                "/admin/email/status",
                "/admin/configuration-readiness",
                "/admin/release",
                "/admin/settings/silent-mode",
                "/admin/practice-catalog",
                "/admin/product-feedback")) {
            for (String token : List.of(MENTOR_TOKEN, MEMBER_TOKEN)) {
                webTestClient
                        .get()
                        .uri(path)
                        .headers(h -> h.setBearerAuth(token))
                        .exchange()
                        .expectStatus()
                        .isForbidden()
                        .expectBody(Void.class);
            }
            webTestClient
                    .get()
                    .uri(path)
                    .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody(Void.class);
        }
        webTestClient
                .get()
                .uri("/workspaces/{workspaceSlug}/members/me", workspace.getWorkspaceSlug())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isNotFound();
    }

    @Test
    void shouldReconstructOpenReviewsIncludingOrdinaryItemReviewsWithoutTheirContent() {
        var team = ownedWorkspace("flow");
        var now = Instant.now();
        long item = sourceEvents(team, now.minusSeconds(12_000), 1, "flow");
        var start = now.minusSeconds(5_400).atOffset(ZoneOffset.UTC);
        var end = now.minusSeconds(1_800).atOffset(ZoneOffset.UTC);
        jdbcTemplate.update("""
                INSERT INTO review (id,workspace_id,item_id,item_kind,kind,origin,status,ordered_at,created_at,
                    completed_at,version_kind,audience,stop_reason)
                SELECT gen_random_uuid(),?,?, 'scm.pull_request','ITEM','REQUEST',result,?,?,?,
                       'ITEM_REVISION',visibility,
                       CASE result WHEN 'FAILED' THEN 'TIMED_OUT' WHEN 'CANCELLED' THEN 'CANCELLED_BY_ADMIN' END
                  FROM (VALUES ('COMPLETE','OPERATIONAL'),('FAILED','OPERATIONAL'),('CANCELLED','OPERATIONAL'),
                               ('COMPLETE','PERSONAL')) AS examples(result,visibility)
                """, team.getId(), item, start, start, end);
        String flow = "$.workspaces[?(@.workspaceId == " + team.getId() + ")]";
        webTestClient
                .get()
                .uri("/admin/overview/operations")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath(flow + ".reviewModelAssigned")
                .isEqualTo(List.of(false))
                .jsonPath(flow + ".hours[4].arrived")
                .isEqualTo(List.of(4))
                .jsonPath(flow + ".hours[4].open")
                .isEqualTo(List.of(4))
                .jsonPath(flow + ".hours[5].open")
                .isEqualTo(List.of(0))
                .jsonPath(flow + ".hours[5].finished")
                .isEqualTo(List.of(2))
                .jsonPath(flow + ".hours[5].failed")
                .isEqualTo(List.of(1))
                .jsonPath(flow + ".hours[5].other")
                .isEqualTo(List.of(1))
                .jsonPath(flow + ".days[?(@.completed == 2)].medianSeconds")
                .isEqualTo(List.of(3600.0))
                .jsonPath(flow + ".days[?(@.completed == 2)].failed")
                .isEqualTo(List.of(1))
                .jsonPath(flow + ".item")
                .isEmpty();
    }

    @Test
    void shouldTimeRecentModelCallsWithoutCountingRefusalsBeforeACall() {
        jdbcTemplate.update("""
                INSERT INTO llm_usage_event(id,job_type,source_type,source_id,model_kind,model,total_calls,
                    occurred_at,started_at,ended_at,call_failure,failed_at)
                SELECT gen_random_uuid(),'PROBE','PROBE',gen_random_uuid(),'CHAT','probe-for-server',calls,
                    start_at,start_at,start_at + interval '2 seconds',
                    jsonb_build_object('kind','PROVIDER','status',503),start_at + interval '2 seconds'
                FROM (VALUES (1,now() - interval '1 minute'),(0,now() - interval '2 minutes'),
                             (1,now() - interval '7 hours')) AS samples(calls,start_at)
                """);
        String model = "$.models[?(@.name == 'probe-for-server')]";
        webTestClient
                .get()
                .uri("/admin/overview/operations")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath(model + ".calls")
                .isEqualTo(List.of(1))
                .jsonPath(model + ".failed")
                .isEqualTo(List.of(1))
                .jsonPath(model + ".medianSeconds")
                .isEqualTo(List.of(2.0));
    }

    @Test
    void shouldPointToTheWorkspaceQueueOnlyForItsAdministrators() {
        var team = ownedWorkspace("queue-access");
        long item = sourceEvents(team, Instant.now().minusSeconds(120), 1, "queue-access");
        var job = UUID.randomUUID();
        jdbcTemplate.update("""
                WITH open_review AS (
                    INSERT INTO review (id,workspace_id,item_id,item_kind,kind,origin,status,ordered_at,created_at,
                        version_kind,audience)
                    VALUES (gen_random_uuid(),?,?, 'scm.pull_request','ITEM','REQUEST','RUNNING',now(),now(),
                            'ITEM_REVISION','PERSONAL') RETURNING id
                ), run AS (
                    INSERT INTO agent_run(id,workspace_id,kind,band,concurrency_key,state,attempt,lease_epoch,
                        leased_until,available_at,created_at,started_at)
                    VALUES (gen_random_uuid(),?,'REVIEW_COMPOSE','BATCH',?,'LEASED',0,1,
                        now() + interval '10 minutes',now(),now(),now()) RETURNING id
                )
                INSERT INTO review_job(id,review_id,workspace_id,run_id,attempt,submitted_at,status,started_at,
                    trace_id,input,config_snapshot)
                SELECT ?,open_review.id,?,run.id,0,now(),'RUNNING',now(),'trace','{}','{}' FROM open_review,run
                """, team.getId(), item, team.getId(), "review:" + job, job, team.getId());
        String run = "$.workspaces[?(@.workspaceId == " + team.getId() + ")].longest[0]";
        webTestClient
                .get()
                .uri("/admin/overview/operations")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath(run + ".delayed")
                .isEqualTo(List.of(false))
                .jsonPath(run + ".stage")
                .isEqualTo(List.of("FEEDBACK"))
                .jsonPath(run + ".queueEntry")
                .doesNotHaveJsonPath()
                .jsonPath(run + ".item")
                .doesNotHaveJsonPath();

        ensureAdminMembership(team);
        webTestClient
                .get()
                .uri("/admin/overview/operations")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath(run + ".queueEntry.jobId")
                .isEqualTo(List.of(job.toString()))
                .jsonPath(run + ".queueEntry.workspaceSlug")
                .isEqualTo(List.of(team.getWorkspaceSlug()))
                .jsonPath(run + ".item")
                .doesNotHaveJsonPath();
    }

    @Test
    void shouldUseTheSameNumberOfQueriesForMoreTeamsOnTheServerOverview() {
        ownedWorkspace("one-team");
        var small = requests.measure(
                webTestClient,
                client -> client.get()
                        .uri("/admin/overview/operations")
                        .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(Void.class));
        for (int i = 0; i < 5; i++) {
            var team = ownedWorkspace("another-team-" + i);
            WorkspaceTestFixtures.connectGitLab(connections, team, "https://gitlab.example.com");
        }
        var larger = requests.measure(
                webTestClient,
                client -> client.get()
                        .uri("/admin/overview/operations")
                        .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(Void.class));
        assertThat(larger.statements()).isEqualTo(small.statements()).isLessThanOrEqualTo(20);
        assertThat(plans.fullScans(larger.sql())).isEmpty();
    }

    @Test
    void shouldCountAllReviewsButOnlyFeedbackOnWorkInCompleteDays() {
        Workspace visible = ownedWorkspace("activity-visible");
        var readers = IntStream.range(0, 5)
                .mapToObj(i -> persistUser("activity-member-" + i))
                .toList();
        readers.forEach(reader -> ensureMembership(visible, reader, WorkspaceRole.MEMBER));
        Workspace small = ownedWorkspace("activity-small");
        var today = Instant.now().truncatedTo(ChronoUnit.DAYS);
        var firstDay = today.minus(7, ChronoUnit.DAYS);
        long item = sourceEvents(visible, firstDay, 5, "current");
        sourceEvents(visible, today.minus(14, ChronoUnit.DAYS), 7, "previous");
        sourceEvents(visible, today.minus(6, ChronoUnit.DAYS), 2, "withheld");
        sourceEvents(small, firstDay, 20, "restricted");
        sourceEvents(visible, today, 10, "unfinished-day");
        for (User reader : readers) {
            feedback(visible, item, accountId(reader), firstDay, "OPERATIONAL", "ON_WORK");
        }
        feedback(visible, item, accountId(readers.getFirst()), firstDay, "PERSONAL", "PRACTICE_PAGE");

        webTestClient
                .get()
                .uri("/admin/overview/activity")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.current.length()")
                .isEqualTo(7)
                .jsonPath("$.previous.length()")
                .isEqualTo(7)
                .jsonPath("$.current[0].incoming")
                .isEqualTo(25)
                .jsonPath("$.current[0].reviews")
                .isEqualTo(6)
                .jsonPath("$.current[0].feedback")
                .isEqualTo(5)
                .jsonPath("$.previous[0].incoming")
                .isEqualTo(7)
                .jsonPath("$.current[1].incoming")
                .isEqualTo(2)
                .jsonPath("$.current[6].incoming")
                .isEqualTo(0)
                .jsonPath("$.queue.head")
                .doesNotHaveJsonPath()
                .jsonPath("$.current[0].subject")
                .doesNotHaveJsonPath();
    }

    private long sourceEvents(Workspace workspace, Instant day, int count, String prefix) {
        long item = Objects.requireNonNull(
                jdbcTemplate.queryForObject("""
                INSERT INTO item (workspace_id, kind, source_id) VALUES (?, 'scm.pull_request', ?)
                RETURNING id
                """, Long.class, workspace.getId(), day.getEpochSecond()));
        jdbcTemplate.update(
                """
                INSERT INTO item_event (id, workspace_id, item_id, name, item_version, source_key, occurred_at, found_by)
                SELECT gen_random_uuid(), ?, ?, 'scm.pull_request.updated', 'v' || n, ? || n, ?, 'WEBHOOK'
                FROM generate_series(1, ?) AS n
                """, workspace.getId(), item, prefix, day.plusSeconds(60).atOffset(ZoneOffset.UTC), count);
        jdbcTemplate.update("""
                INSERT INTO item_event (id, workspace_id, item_id, name, item_version, source_key, occurred_at, found_by)
                VALUES (gen_random_uuid(), ?, ?, 'scm.pull_request.updated', 'requested', ?, ?, 'REQUEST')
                """, workspace.getId(), item, prefix + "-private-request", day.atOffset(ZoneOffset.UTC));
        return item;
    }

    private void feedback(
            Workspace workspace, long item, long account, Instant day, String audience, String destination) {
        var review = UUID.randomUUID();
        var time = day.plusSeconds(600).atOffset(ZoneOffset.UTC);
        jdbcTemplate.update("""
                INSERT INTO review (id, workspace_id, item_id, item_kind, origin, status, ordered_at, completed_at,
                    version_kind, audience)
                VALUES (?, ?, ?, 'scm.pull_request', 'REQUEST', 'COMPLETE', ?, ?, 'ITEM_REVISION', ?)
                """, review, workspace.getId(), item, time, time, audience);
        jdbcTemplate.update("""
                INSERT INTO feedback (id, workspace_id, review_id, item_id, item_kind, person_account_id,
                    destination, state, body, created_at, delivered_at)
                VALUES (gen_random_uuid(), ?, ?, ?, 'scm.pull_request', ?, ?, 'DELIVERED', 'Example feedback', ?, ?)
                """, workspace.getId(), review, item, account, destination, time, time);
    }

    @Test
    void shouldListTheWorkspaceWithARefusedConnection() {
        Workspace refused = ownedWorkspace("refused-connection");
        Workspace working = ownedWorkspace("working-connection");
        WorkspaceTestFixtures.connectGitLab(connections, refused, "https://gitlab.example.com");
        WorkspaceTestFixtures.connectGitLab(connections, working, "https://gitlab.example.com");
        long connection = connections
                .findActiveId(refused.getId(), IntegrationKind.GITLAB)
                .orElseThrow();
        connectionProblems.report(connection, refused.getId(), ConnectionProblemType.CREDENTIAL_REFUSED, false);
        var sync = new SyncJob(
                refused.getId(),
                connection,
                IntegrationKind.GITLAB,
                SyncJobType.INITIAL,
                SyncJobTrigger.LIFECYCLE,
                null);
        sync.setStatus(SyncJobStatus.SUCCEEDED);
        sync.setFinishedAt(Instant.parse("2026-10-25T10:00:00Z"));
        syncJobs.save(sync);
        webTestClient
                .get()
                .uri("/admin/overview/operations")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.inboxes[?(@.workspaceId == %d)].syncedAt".formatted(refused.getId()))
                .isEqualTo(List.of("2026-10-25T10:00:00Z"));

        webTestClient
                .get()
                .uri("/admin/workspaces/health")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.refusedWorkspaceIds[?(@ == %d)]".formatted(refused.getId()))
                .isNotEmpty()
                .jsonPath("$.refusedWorkspaceIds[?(@ == %d)]".formatted(working.getId()))
                .isEmpty()
                .jsonPath("$.workspaces[?(@.workspaceId == %d)].lastSuccessfulSyncAt".formatted(refused.getId()))
                .isEqualTo(List.of("2026-10-25T10:00:00Z"))
                .jsonPath("$.workspaces[?(@.workspaceId == %d)].lastSuccessfulSyncAt".formatted(working.getId()))
                .isEmpty();

        webTestClient
                .get()
                .uri("/admin/overview")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.refusedConnections[?(@.workspaceId == %d)].kind".formatted(refused.getId()))
                .isEqualTo(List.of("GITLAB"))
                .jsonPath("$.refusedConnections[?(@.workspaceId == %d)].since".formatted(refused.getId()))
                .isNotEmpty();
    }

    @Test
    void shouldKeepSilentModeOutOfTheOverviewRead() {
        webTestClient
                .get()
                .uri("/admin/overview")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.checkedAt")
                .isNotEmpty()
                .jsonPath("$.silentMode")
                .doesNotExist();
    }

    @Test
    void shouldCountMembersInASmallSuspendedTeam() {
        User owner = persistUser("quiet-owner");
        Workspace ws = createWorkspace("quiet-space", "Quiet", "quiet", AccountType.ORG, owner);
        ensureMembership(ws, owner, WorkspaceRole.OWNER);
        ensureMembership(ws, persistUser("quiet-member"), WorkspaceRole.MEMBER);
        jdbcTemplate.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", ws.getId());

        AdminWorkspaceViewDTO quiet = list().stream()
                .filter(w -> ws.getWorkspaceSlug().equals(w.workspaceSlug()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("seeded workspace not in the admin overview"));

        assertThat(quiet.memberCount()).isEqualTo(2);
    }

    @Test
    void shouldReadAsOftenForMoreWorkspaces() {
        Workspace gitLab = ownedWorkspace("first");
        WorkspaceTestFixtures.connectGitLab(connections, gitLab, "https://gitlab.example.com");
        int reads = statements.measure(workspaces::listAll).sql().size();
        Workspace unconnected = ownedWorkspace("second");
        WorkspaceTestFixtures.connectGitLab(connections, ownedWorkspace("third"), "https://gitlab.example.com");

        var more = statements.measure(workspaces::listAll);

        assertThat(more.sql()).as("one read of each kind for all workspaces").hasSize(reads);
        assertThat(more.value())
                .filteredOn(
                        view -> view.id().equals(gitLab.getId()) || view.id().equals(unconnected.getId()))
                .extracting(AdminWorkspaceViewDTO::id, AdminWorkspaceViewDTO::providerType)
                .containsExactlyInAnyOrder(
                        tuple(gitLab.getId(), IdentityProviderType.GITLAB), tuple(unconnected.getId(), null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"BLOCKED", "DELETING", "DELETED"})
    void shouldNameTheLongestStandingOwnerWhoCanAct(String status) {
        User newer = persistUser("newer-owner");
        User longest = persistUser("longest-owner");
        assertThat(accountId(newer))
                .as("the order of the accounts names the wrong owner")
                .isLessThan(accountId(longest));
        Workspace ws = ownedWorkspace("shared", longest);
        own(ws, newer);
        assertThat(listed(ws).ownerLogin()).isEqualTo(longest.getName());

        end(longest, status);

        AdminWorkspaceViewDTO oneLeft = listed(ws);
        assertThat(oneLeft.ownerLogin()).isEqualTo(newer.getName());
        assertThat(oneLeft.hasOwner()).isTrue();

        end(newer, status);

        AdminWorkspaceViewDTO noneLeft = listed(ws);
        assertThat(noneLeft.ownerLogin()).isNull();
        assertThat(noneLeft.hasOwner()).isFalse();
    }

    @Test
    void shouldLeaveOutAPersonalSpaceAndItsUnreadableConnection() {
        User person = persistUser("space-person");
        Workspace team = ownedWorkspace("team", person);
        long space = PersonalSpaceFixtures.insert(jdbcTemplate, accountId(person));
        WorkspaceTestFixtures.connectGitLab(
                connections, workspaceRows.findById(space).orElseThrow(), "https://gitlab.example.com");
        jdbcTemplate.update(
                "UPDATE connection SET config = config || '{\"tokenMetadata\": \"broken\"}' WHERE workspace_id = ?",
                space);
        try {
            assertThatThrownBy(connections::findAll).isInstanceOf(RuntimeException.class);

            assertThat(list())
                    .extracting(AdminWorkspaceViewDTO::id)
                    .contains(team.getId())
                    .doesNotContain(space);
        } finally {
            jdbcTemplate.update("DELETE FROM connection WHERE workspace_id = ?", space);
        }
    }

    private void end(User owner, String status) {
        jdbcTemplate.update(
                "UPDATE account SET status = ?, deleted_at = CASE WHEN ? = 'BLOCKED' THEN NULL ELSE now() END WHERE id = ?",
                status,
                status,
                accountId(owner));
    }

    private AdminWorkspaceViewDTO listed(Workspace ws) {
        return list().stream()
                .filter(view -> view.id().equals(ws.getId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("seeded workspace not in the admin overview"));
    }

    private Workspace ownedWorkspace(String name) {
        return ownedWorkspace(name, persistUser(name + "-owner"));
    }

    private Workspace ownedWorkspace(String name, User owner) {
        Workspace ws = createWorkspace(name + "-space", name, name, AccountType.ORG, owner);
        own(ws, owner);
        return ws;
    }

    private void own(Workspace ws, User owner) {
        ensureMembership(ws, owner, WorkspaceRole.OWNER);
        jdbcTemplate.update("UPDATE account SET status = 'ACTIVE' WHERE id = ?", accountId(owner));
    }

    private List<AdminWorkspaceViewDTO> list() {
        return Objects.requireNonNull(webTestClient
                .get()
                .uri("/admin/workspaces")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(AdminWorkspaceViewDTO.class)
                .returnResult()
                .getResponseBody());
    }

    @Test
    void nonAdminIsForbidden() {
        webTestClient
                .get()
                .uri("/admin/workspaces")
                .headers(h -> h.setBearerAuth(MENTOR_TOKEN))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }
}
