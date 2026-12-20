package de.tum.cit.aet.hephaestus.work.integration.submission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.project.TeamProjectService;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Who may list a team's submitted versions, and what the list says of them. */
class TeamVersionHistoryIntegrationTest extends BaseIntegrationTest {
    private static final Instant MORNING =
            Instant.now().minus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);

    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JsonMapper mapper;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private TeamProjectService teamProjects;

    @Autowired
    private TeamVersionHistory history;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private QueryPlans plans;

    private Workspace course;
    private Workspace otherCourse;
    private long student;
    private long classmate;
    private UUID team;
    private long board;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        course = workspace("course");
        otherCourse = workspace("other-course");
        student = member(course, WorkspaceRole.MEMBER);
        classmate = member(course, WorkspaceRole.MEMBER);
        team = team(course, student, classmate);
        board = item(course, team);
    }

    @Test
    void shouldListTheVersionsOfEveryItemOfTheTeamNewestFirstForAnyCurrentMember() {
        long poster = item(course, team);
        UUID first = version(course, board, 1, MORNING, "Cup return");
        UUID second = version(course, poster, 1, MORNING.plusSeconds(60), "Poster");
        UUID third = version(course, board, 2, MORNING.plusSeconds(120), null);
        UUID otherTeam = team(course, student);
        version(course, item(course, otherTeam), 1, MORNING.plusSeconds(180), "Another team's work");

        for (long reader : new long[] {student, classmate}) {
            var page = page(reader, "");
            assertThat(ids(page)).containsExactly(third, second, first);
            assertThat(page.has("nextCursor") && !page.path("nextCursor").isNull())
                    .isFalse();
        }
        var rows = page(student, "").path("content");
        assertThat(rows.get(0).path("title").isString()).isFalse();
        assertThat(rows.get(0).path("number").asInt()).isEqualTo(2);
        assertThat(rows.get(1).path("itemId").asLong()).isEqualTo(poster);
        assertThat(rows.get(2).path("title").asString()).isEqualTo("Cup return");
        assertThat(rows.get(2).path("available").asBoolean()).isTrue();
        assertThat(Instant.parse(rows.get(2).path("submittedAt").asString())).isEqualTo(MORNING);
        assertThat(rows.get(2).propertyNames())
                .as("no submitter, no reason and no review state")
                .containsExactlyInAnyOrder("versionId", "itemId", "number", "title", "submittedAt", "available");
    }

    /** An ended or withheld version keeps its row. The rows differ in nothing that tells the reason. */
    @ParameterizedTest
    @ValueSource(strings = {"withdrawn", "expired", "past its expiry date", "item removed", "submitter restricted"})
    void shouldKeepAnEndedVersionInTheListWithoutItsTitleOrTheReason(String end) {
        UUID version = version(course, board, 1, MORNING, "Cup return");
        UUID kept = version(course, item(course, team), 1, MORNING.minusSeconds(60), "Poster", classmate);
        switch (end) {
            case "withdrawn" -> end(version, "WITHDRAWN");
            case "expired" -> end(version, "EXPIRED");
            // The job has not ended it yet, so its title is still stored.
            case "past its expiry date" ->
                jdbc.update(
                        "UPDATE team_item_version SET expires_at = now() - interval '1 minute' WHERE id = ?", version);
            case "item removed" -> jdbc.update("UPDATE team_item SET removed_at = now() WHERE id = ?", board);
            case "submitter restricted" ->
                jdbc.update("UPDATE account SET status = 'DELETING' WHERE id = ?", student);
            default -> throw new IllegalArgumentException(end);
        }

        var page = page(classmate, "");

        assertThat(ids(page)).containsExactly(version, kept);
        var ended = page.path("content").get(0);
        assertThat(ended.path("available").asBoolean()).isFalse();
        assertThat(ended.propertyNames())
                .as("no title, and nothing that tells how it ended")
                .containsExactlyInAnyOrder("versionId", "itemId", "number", "submittedAt", "available");
        assertThat(ended.path("number").asInt()).isEqualTo(1);
        assertThat(page.path("content").get(1).path("title").asString()).isEqualTo("Poster");
    }

    /** Two versions of one instant stay in one order, so no page repeats or skips one. */
    @Test
    void shouldReadEveryVersionOnceAcrossPagesAlsoWhenTwoShareOneInstant() {
        List<UUID> tied = new ArrayList<>();
        for (int item = 0; item < 4; item++) tied.add(version(course, item(course, team), 1, MORNING, "Work"));
        UUID newest = version(course, board, 1, MORNING.plusSeconds(1), "Work");

        List<UUID> read = new ArrayList<>();
        @Nullable String cursor = null;
        do {
            var page = page(student, "?size=2" + (cursor == null ? "" : "&cursor=" + cursor));
            assertThat(ids(page)).hasSizeLessThanOrEqualTo(2);
            read.addAll(ids(page));
            // A version that the team submits between two reads moves nothing.
            if (cursor == null) version(course, item(course, team), 1, MORNING.plusSeconds(2), "Later");
            cursor =
                    page.path("nextCursor").isString() ? page.path("nextCursor").asString() : null;
        } while (cursor != null);

        List<UUID> expected = new ArrayList<>(List.of(newest));
        expected.addAll(tied.stream()
                .sorted(Comparator.comparing(UUID::toString).reversed())
                .toList());
        assertThat(read)
                .as("versions of one instant follow by id, highest first")
                .isEqualTo(expected);
    }

    @Test
    void shouldAnswerAnEmptyPageForATeamThatSubmittedNothing() {
        assertThat(ids(page(student, ""))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"?size=0", "?size=101", "?cursor=not-a-cursor"})
    void shouldRefuseAPageThatIsNoPage(String query) {
        list(course, student, team, query).expectStatus().isBadRequest().expectBody(Void.class);
    }

    /** A restriction covers the work, not one submission, so it also withholds a version that another member sent. */
    @Test
    void shouldWithholdEveryVersionOfTheWorkOfARestrictedSubmitter() {
        version(course, board, 1, MORNING, "Cup return", student);
        version(course, board, 2, MORNING.plusSeconds(60), "Cup return", classmate);
        version(course, item(course, team), 1, MORNING.minusSeconds(60), "Poster", classmate);

        jdbc.update("UPDATE account SET status = 'DELETING' WHERE id = ?", student);

        assertThat(page(classmate, "")
                        .path("content")
                        .valueStream()
                        .map(row -> row.path("available").asBoolean())
                        .toList())
                .containsExactly(false, false, true);
        assertThat(page(classmate, "").toString()).doesNotContain("Cup return");
    }

    /** Each of these reads the same, so a guessed id tells nothing. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "member outside the team",
                "workspace admin outside the team",
                "member of another team",
                "former member",
                "blocked account",
                "team mentor off",
                "removed team",
                "team of another workspace",
                "another workspace",
            })
    void shouldAnswerAsForAnUnknownTeamWhenTheCallerMayNotReadIt(String refusal) {
        version(course, board, 1, MORNING, "Cup return");
        UUID unknownTeam = UUID.randomUUID();
        var unknown = notFound(list(course, student, unknownTeam, ""), unknownTeam);
        long caller = student;
        UUID path = team;
        Workspace workspace = course;
        switch (refusal) {
            case "member outside the team" -> caller = member(course, WorkspaceRole.MEMBER);
            case "workspace admin outside the team" -> caller = member(course, WorkspaceRole.ADMIN);
            case "member of another team" -> {
                caller = member(course, WorkspaceRole.MEMBER);
                team(course, caller);
            }
            case "former member" -> {
                teamProjects.leave(id(course), team, classmate);
                caller = classmate;
            }
            case "blocked account" -> jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", student);
            case "team mentor off" ->
                jdbc.update("UPDATE workspace SET team_mentor_enabled = false WHERE id = ?", id(course));
            case "removed team" -> jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", team);
            case "team of another workspace" -> {
                memberships.createMembership(otherCourse, student, WorkspaceRole.MEMBER);
                path = team(otherCourse, student);
                version(otherCourse, item(otherCourse, path), 1, MORNING, "Another course's work");
            }
            case "another workspace" -> {
                memberships.createMembership(otherCourse, student, WorkspaceRole.MEMBER);
                workspace = otherCourse;
            }
            default -> throw new IllegalArgumentException(refusal);
        }

        assertThat(notFound(list(workspace, caller, path, ""), path)).isEqualTo(unknown);
    }

    /** Team mentoring off hides the history and deletes nothing: turned on again, the same page reads. */
    @Test
    void shouldReadTheSameHistoryOnceTeamMentoringIsBackOn() {
        version(course, board, 1, MORNING, "Cup return");
        String shown = page(student, "").toString();
        jdbc.update("UPDATE workspace SET team_mentor_enabled = false WHERE id = ?", id(course));
        UUID unknownTeam = UUID.randomUUID();

        assertThat(notFound(list(course, student, team, ""), team))
                .isEqualTo(notFound(list(course, student, unknownTeam, ""), unknownTeam));

        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", id(course));

        assertThat(page(student, "").toString()).isEqualTo(shown);
    }

    /** A suspension that commits after the filter has admitted the request must still refuse the read. */
    @Test
    void shouldRefuseTheReadWhenTheWorkspaceIsSuspendedAfterTheRequestWasAdmitted() {
        version(course, board, 1, MORNING, "Cup return");
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", id(course));

        assertThatThrownBy(() -> history.list(id(course), team, student, null, 25))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void shouldReadAPageInAFixedNumberOfStatementsThroughIndexes() {
        version(course, board, 1, MORNING, "Cup return");
        var few = reads.measure(() -> history.list(id(course), team, student, null, 25));
        for (int number = 2; number <= 10; number++)
            version(course, board, number, MORNING.plusSeconds(number), "Work");

        var many = reads.measure(() -> history.list(id(course), team, student, null, 25));

        assertThat(many.value().content()).hasSize(10);
        assertThat(many.cost().statements()).isEqualTo(few.cost().statements());
        assertThat(plans.fullScans(many.sql())).isEmpty();
    }

    @Test
    void shouldRefuseACallerWithoutAnAccount() {
        client.get()
                .uri("/workspaces/{slug}/team-projects/{team}/versions", course.getWorkspaceSlug(), team)
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }

    private WebTestClient.ResponseSpec list(Workspace workspace, long account, UUID teamId, String query) {
        return client.get()
                .uri("/workspaces/{slug}/team-projects/{team}/versions" + query, workspace.getWorkspaceSlug(), teamId)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange();
    }

    private JsonNode page(long account, String query) {
        return mapper.readTree(Objects.requireNonNull(list(course, account, team, query)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody()));
    }

    private static List<UUID> ids(JsonNode page) {
        List<UUID> ids = new ArrayList<>();
        page.path("content")
                .forEach(row -> ids.add(UUID.fromString(row.path("versionId").asString())));
        return ids;
    }

    /** The 404 body without the asked id, which must not differ between an unknown team and one that is not readable. */
    private static String notFound(WebTestClient.ResponseSpec response, UUID asked) {
        return Objects.requireNonNull(response.expectStatus()
                        .isNotFound()
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody())
                .replaceAll("\"(instance|requestId)\":\"[^\"]*\"", "")
                .replace(asked.toString(), "");
    }

    private void end(UUID version, String state) {
        jdbc.update("UPDATE team_item_version SET state = ?, title = NULL WHERE id = ?", state, version);
    }

    private Workspace workspace(String name) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                name + "-" + UUID.randomUUID().toString().substring(0, 8)));
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", workspace.getId());
        return workspace;
    }

    private long member(Workspace workspace, WorkspaceRole role) {
        long account =
                Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                        .getId());
        memberships.createMembership(workspace, account, role);
        return account;
    }

    private UUID team(Workspace workspace, long... accountIds) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                id,
                id(workspace));
        for (long account : accountIds)
            jdbc.update(
                    "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                            + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                    id(workspace),
                    id,
                    account);
        return id;
    }

    private long item(Workspace workspace, UUID teamId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at) VALUES (?, ?, 'team.board', now())"
                        + " RETURNING id",
                Long.class,
                id(workspace),
                teamId));
    }

    private UUID version(Workspace workspace, long item, int number, Instant submittedAt, @Nullable String title) {
        return version(workspace, item, number, submittedAt, title, student);
    }

    private UUID version(
            Workspace workspace,
            long item,
            int number,
            Instant submittedAt,
            @Nullable String title,
            long submitter) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at, title)"
                        + " VALUES (?, ?, ?, ?, ?, ?, gen_random_uuid(), 'AVAILABLE', now() + interval '30 days', ?)",
                id,
                id(workspace),
                item,
                number,
                submitter,
                Timestamp.from(submittedAt),
                title);
        return id;
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }
}
