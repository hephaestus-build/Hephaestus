package de.tum.cit.aet.hephaestus.integration.submission.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.CaptureRoute;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.Draft;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.Sender;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.Submitted;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.practices.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.workspace.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import java.io.IOException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.node.ObjectNode;

/** The scope of submitted work and its reviews with two team projects in one workspace. */
class TeamWorkScopeIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String RETENTION = "/admin/team-work/retention";
    private static final ItemKind BOARD = new ItemKind("team.board");

    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TeamSubmissions submissions;

    @Autowired
    private TeamVersionExpirySweeper expiry;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private TeamStorageData teams;

    private ReviewIntegrationData.Scenario scenario;
    private Workspace workspace;
    private Workspace other;
    private long admin;
    private long outsider;
    private Project a;
    private Project b;

    private record Project(UUID team, long member, UUID version) {}

    private record Reviewed(UUID baseline, UUID review, UUID result, UUID version) {}

    private record StoredVersion(String row, List<@Nullable String> snapshots) {}

    @BeforeEach
    void setUp() throws IOException {
        scenario = data.scenario();
        workspace = scenario.workspace();
        other = data.scenario().workspace();
        enableTeamMentoring(workspace);
        enableTeamMentoring(other);
        admin = member(workspace, "Workspace admin", WorkspaceRole.ADMIN);
        outsider = member(other, "Other workspace member", WorkspaceRole.MEMBER);
        a = project(workspace, "A");
        b = project(workspace, "B");
    }

    @Test
    void shouldShortenBothProjectsWhenTheWorkspaceEndIsSetUnderTodaysRetentionRule() throws IOException {
        var elsewhere = project(other, "C");
        Instant beforeA = expiresAt(a);
        Instant beforeB = expiresAt(b);
        var beforeElsewhere = stored(elsewhere);
        assertThat(beforeElsewhere.snapshots()).isNotEmpty();
        LocalDate endsOn = LocalDate.now(ZoneOffset.UTC).plusDays(10);
        Instant keepUntil = endsOn.plusMonths(6).plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        assertThat(beforeA).isAfter(keepUntil);
        assertThat(beforeB).isAfter(keepUntil);

        var request = Map.of("courseEndsOn", endsOn.toString());
        var confirmed = Map.of("courseEndsOn", endsOn.toString(), "confirm", true);
        retention(request)
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.versionsShortened")
                .isEqualTo(2);
        assertThat(expiresAt(a)).isEqualTo(beforeA);
        assertThat(expiresAt(b)).isEqualTo(beforeB);

        retention(confirmed)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.courseEndsOn")
                .isEqualTo(endsOn.toString());

        assertThat(expiresAt(a)).isEqualTo(keepUntil);
        assertThat(expiresAt(b)).isEqualTo(keepUntil);
        assertThat(stored(elsewhere)).isEqualTo(beforeElsewhere);
    }

    @Test
    void shouldExpireOnlyTheDueVersionWhenTheExpiryJobRuns() {
        var beforeB = stored(b);
        assertThat(stored(a).snapshots()).isNotEmpty();
        assertThat(beforeB.snapshots()).isNotEmpty();
        assertThat(state(a)).isEqualTo("AVAILABLE");
        assertThat(state(b)).isEqualTo("AVAILABLE");
        jdbc.update("UPDATE team_item_version SET expires_at = now() - interval '1 minute' WHERE id = ?", a.version());

        expiry.sweepNow();

        assertThat(state(a)).isEqualTo("EXPIRED");
        assertThat(stored(a).snapshots()).isEmpty();
        assertThat(stored(b)).isEqualTo(beforeB);
    }

    @Test
    void shouldHideOtherVersionsFromWithdrawalAndLeaveBIntactWhenAWithdraws() {
        var beforeA = stored(a);
        var beforeB = stored(b);
        assertThat(beforeA.snapshots()).isNotEmpty();
        assertThat(beforeB.snapshots()).isNotEmpty();
        var unknown = notFound(withdraw(workspace, a.member(), a.team(), UUID.randomUUID()));
        assertThat(notFound(withdraw(workspace, a.member(), b.team(), b.version())))
                .isEqualTo(unknown);
        assertThat(notFound(withdraw(workspace, a.member(), a.team(), b.version())))
                .isEqualTo(unknown);
        // Workspace-wide read access does not confer withdrawal rights.
        assertThat(notFound(withdraw(workspace, admin, a.team(), a.version()))).isEqualTo(unknown);
        assertThat(notFound(withdraw(workspace, admin, b.team(), b.version()))).isEqualTo(unknown);
        var unknownWorkspace = unknownWorkspace(HttpMethod.DELETE, versionPath(a.team(), a.version()));
        for (var project : List.of(a, b)) {
            assertThat(notFound(withdraw(workspace, outsider, project.team(), project.version())))
                    .isEqualTo(unknownWorkspace);
            assertThat(notFound(withdraw(other, outsider, project.team(), project.version())))
                    .isEqualTo(unknown);
        }
        assertThat(stored(a)).isEqualTo(beforeA);
        assertThat(stored(b)).isEqualTo(beforeB);

        withdraw(workspace, a.member(), a.team(), a.version())
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        assertThat(state(a)).isEqualTo("WITHDRAWN");
        assertThat(stored(a).snapshots()).isEmpty();
        assertThat(state(b)).isEqualTo("AVAILABLE");
        assertThat(stored(b)).isEqualTo(beforeB);

        withdraw(workspace, b.member(), b.team(), b.version())
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        assertThat(state(b)).isEqualTo("WITHDRAWN");
        assertThat(stored(b).snapshots()).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(ReadRoute.class)
    void shouldKeepTeamReadsWithinTheirProjectExceptForTodaysWorkspaceAdminAccess(ReadRoute route) throws IOException {
        var reviewA = reviewed(a);
        var reviewB = reviewed(b);
        String pathA = route.path(a.team(), reviewA.review(), reviewA.baseline());
        String pathB = route.path(b.team(), reviewB.review(), reviewB.baseline());
        String missing = route.path(UUID.randomUUID(), UUID.randomUUID(), reviewB.baseline());

        assertRead(route, get(workspace, a.member(), pathA), reviewA);
        assertRead(route, get(workspace, b.member(), pathB), reviewB);
        assertRead(route, get(workspace, admin, pathA), reviewA);
        assertRead(route, get(workspace, admin, pathB), reviewB);
        assertThat(notFound(get(workspace, a.member(), pathB)))
                .isEqualTo(notFound(get(workspace, a.member(), missing)));

        var unknownWorkspace = unknownWorkspace(HttpMethod.GET, pathA);
        var unknownInOther = notFound(get(other, outsider, missing));
        for (String path : List.of(pathA, pathB)) {
            assertThat(notFound(get(workspace, outsider, path))).isEqualTo(unknownWorkspace);
            assertThat(notFound(get(other, outsider, path))).isEqualTo(unknownInOther);
        }
    }

    @Test
    void shouldShowNoComparisonWhenTheBaselineIsForAnotherTeam() throws IOException {
        var reviewA = reviewed(a);
        var reviewB = reviewed(b);
        assertRead(
                ReadRoute.COMPARE,
                get(workspace, a.member(), ReadRoute.COMPARE.path(a.team(), reviewA.review(), reviewA.baseline())),
                reviewA);
        assertRead(
                ReadRoute.COMPARE,
                get(workspace, b.member(), ReadRoute.COMPARE.path(b.team(), reviewB.review(), reviewB.baseline())),
                reviewB);

        for (UUID baseline : List.of(reviewB.baseline(), UUID.randomUUID())) {
            get(workspace, a.member(), ReadRoute.COMPARE.path(a.team(), reviewA.review(), baseline))
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.comparison")
                    .isEqualTo("NOT_COMPARABLE")
                    .jsonPath("$.problems")
                    .isEmpty();
        }
    }

    @Test
    void shouldLeaveOnlyTheCallersMembershipAndTreatLeavingAnotherExistingTeamAsANoOp() {
        leave(a.member(), b.team()).expectStatus().isNoContent().expectBody(Void.class);
        leave(a.member(), UUID.randomUUID()).expectStatus().isNotFound().expectBody(Void.class);
        assertThat(teamMembers(a)).containsExactly(a.member());
        assertThat(teamMembers(b)).containsExactly(b.member());

        leave(a.member(), a.team()).expectStatus().isNoContent().expectBody(Void.class);

        assertThat(teamMembers(a)).isEmpty();
        assertThat(teamMembers(b)).containsExactly(b.member());
    }

    private enum ReadRoute {
        LIST,
        DETAIL,
        RESULTS,
        COMPARE,
        COVERAGE;

        String path(UUID team, UUID review, UUID baseline) {
            return switch (this) {
                case LIST -> "/team-projects/" + team + "/reviews";
                case DETAIL -> "/reviews/" + review;
                case RESULTS -> "/reviews/" + review + "/results";
                case COMPARE -> "/reviews/" + review + "/compare?baseline=" + baseline;
                case COVERAGE -> "/team-projects/" + team + "/reviews/" + review + "/coverage";
            };
        }
    }

    private static void assertRead(ReadRoute route, WebTestClient.ResponseSpec response, Reviewed reviewed) {
        var body = response.expectStatus().isOk().expectBody();
        switch (route) {
            case LIST ->
                body.jsonPath("$.content[*].id")
                        .value((List<String> ids) -> assertThat(ids)
                                .containsExactlyInAnyOrder(
                                        reviewed.review().toString(),
                                        reviewed.baseline().toString()));
            case DETAIL ->
                body.jsonPath("$.id")
                        .isEqualTo(reviewed.review().toString())
                        .jsonPath("$.contentState")
                        .isEqualTo("SHOWN")
                        .jsonPath("$.reviewedVersion.versionId")
                        .isEqualTo(reviewed.version().toString());
            case RESULTS ->
                body.jsonPath("$.content[*].id")
                        .value((List<String> ids) -> assertThat(ids)
                                .containsExactly(reviewed.result().toString()));
            case COMPARE ->
                body.jsonPath("$.comparison")
                        .isEqualTo("COMPARABLE")
                        .jsonPath("$.problems[0].problem.resultId")
                        .isEqualTo(reviewed.result().toString());
            case COVERAGE ->
                body.jsonPath("$.reviewId")
                        .isEqualTo(reviewed.review().toString())
                        .jsonPath("$.contentState")
                        .isEqualTo("SHOWN")
                        .jsonPath("$.practices[0].item.resultId")
                        .isEqualTo(reviewed.result().toString());
        }
    }

    private void enableTeamMentoring(Workspace target) {
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", id(target));
    }

    private long member(Workspace target, String name, WorkspaceRole role) {
        long account = Objects.requireNonNull(persistAccount(name).getId());
        workspaceMembershipService.createMembership(target, account, role);
        return account;
    }

    private Project project(Workspace target, String name) throws IOException {
        long member = member(target, "Member " + name, WorkspaceRole.MEMBER);
        UUID team = teams.team(target, member);
        var version = submit(target, team, member, null, "figma-v1.json", name);
        return new Project(team, member, version.versionId());
    }

    private Submitted submit(
            Workspace target, UUID team, long member, @Nullable Long item, String fixture, String title)
            throws IOException {
        var document = new ClassPathResource("team-review/" + fixture).getContentAsByteArray();
        return submissions.submit(
                new Sender(id(target), team, member),
                CaptureRoute.PLUGIN_CAPTURE,
                new Draft(item, BOARD, "figma-selection/1", document, title, null, null),
                UUID.randomUUID());
    }

    private Reviewed reviewed(Project project) throws IOException {
        long teamItem = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT item_id FROM team_item_version WHERE id = ?", Long.class, project.version()));
        long item = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM item WHERE workspace_id = ? AND kind = ? AND source_id = ?",
                Long.class,
                id(workspace),
                BOARD.value(),
                teamItem));
        // The member routes read sealed reviews. The fixture writes the seals as admission would.
        var latest = submit(workspace, project.team(), project.member(), teamItem, "figma-v2.json", "Updated board");
        Instant baselineAt = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(1);
        UUID prior = observation(project.team(), item, project.version(), baselineAt);
        UUID result = observation(project.team(), item, latest.versionId(), baselineAt.plusSeconds(1));
        jdbc.update("""
                INSERT INTO problem_lineage(id, workspace_id, result_id, prior_result_id, problem_id, prior_problem_id,
                  comparison, recorded_at)
                SELECT gen_random_uuid(), n.workspace_id, n.result_id, p.result_id, n.id, p.id, 'UNCHANGED', now()
                FROM problem n JOIN problem p ON p.result_id = ? WHERE n.result_id = ?
                """, prior, result);
        return new Reviewed(reviewOf(prior), reviewOf(result), result, latest.versionId());
    }

    private UUID observation(UUID team, long item, UUID version, Instant at) {
        UUID result = teams.resultWithProblem(
                scenario, "TEAM", team, "SUBMITTED_VERSION", item, version.toString(), null, at);
        UUID review = reviewOf(result);
        jdbc.update(
                "UPDATE review SET sealed_at = ?, completed_at = ?, status = 'COMPLETE' WHERE id = ?",
                Timestamp.from(at),
                Timestamp.from(at),
                review);
        assertThat(jdbc.update(
                        "UPDATE review_item SET result_id = ?, state = 'JUDGED' WHERE review_id = ?", result, review))
                .isOne();
        return result;
    }

    private UUID reviewOf(UUID result) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT review_id FROM result WHERE id = ?", UUID.class, result));
    }

    private Instant expiresAt(Project project) {
        return Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT expires_at FROM team_item_version WHERE id = ?", Timestamp.class, project.version()))
                .toInstant();
    }

    private String state(Project project) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT state FROM team_item_version WHERE id = ?", String.class, project.version()));
    }

    private StoredVersion stored(Project project) {
        var row = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT to_jsonb(v)::text FROM team_item_version v WHERE id = ?", String.class, project.version()));
        var snapshots = jdbc.queryForList(
                "SELECT to_jsonb(s)::text FROM team_snapshot s WHERE version_id = ? ORDER BY id",
                String.class,
                project.version());
        return new StoredVersion(row, snapshots);
    }

    private List<@Nullable Long> teamMembers(Project project) {
        return jdbc.queryForList(
                "SELECT account_id FROM project_team_member WHERE team_id = ?", Long.class, project.team());
    }

    private WebTestClient.ResponseSpec retention(Object body) {
        return client.put()
                .uri(root(workspace.getWorkspaceSlug()) + RETENTION)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + admin))
                .bodyValue(body)
                .exchange();
    }

    private WebTestClient.ResponseSpec withdraw(Workspace target, long reader, UUID team, UUID version) {
        return request(HttpMethod.DELETE, target.getWorkspaceSlug(), reader, versionPath(team, version));
    }

    private WebTestClient.ResponseSpec leave(long reader, UUID team) {
        return request(
                HttpMethod.DELETE, workspace.getWorkspaceSlug(), reader, "/team-projects/" + team + "/members/me");
    }

    private WebTestClient.ResponseSpec get(Workspace target, long reader, String route) {
        return request(HttpMethod.GET, target.getWorkspaceSlug(), reader, route);
    }

    private WebTestClient.ResponseSpec request(HttpMethod method, String slug, long reader, String route) {
        return client.method(method)
                .uri(root(slug) + route)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + reader))
                .exchange();
    }

    private static ObjectNode notFound(WebTestClient.ResponseSpec response) {
        var problem = Objects.requireNonNull(response.expectStatus()
                .isNotFound()
                .expectBody(ObjectNode.class)
                .returnResult()
                .getResponseBody());
        problem.remove(List.of("instance", "requestId"));
        return problem;
    }

    private ObjectNode unknownWorkspace(HttpMethod method, String route) {
        String missingSlug = "missing-" + UUID.randomUUID();
        var problem = notFound(request(method, missingSlug, outsider, route));
        String detail = problem.path("detail").asString();
        assertThat(detail).contains(missingSlug);
        problem.put("detail", detail.replace(missingSlug, workspace.getWorkspaceSlug()));
        return problem;
    }

    private static String versionPath(UUID team, UUID version) {
        return "/team-projects/" + team + "/versions/" + version;
    }

    private static String root(String slug) {
        return "/workspaces/" + slug;
    }

    private static long id(Workspace target) {
        return Objects.requireNonNull(target.getId());
    }
}
