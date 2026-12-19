package de.tum.cit.aet.hephaestus.reviews.practices.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;

/**
 * The member routes of a team project's reviews. Current members read the team's reviews. Other readers get the
 * answer for an unknown review. A joined before the reviews sealed, C after the first one sealed. The rows are
 * written with SQL, because nothing writes team reviews yet.
 */
class TeamReviewRoutesIntegrationTest extends BaseIntegrationTest {
    private static final Instant JOINED = Instant.parse("2026-10-01T08:00:00Z");
    private static final Instant SEALED = JOINED.plus(Duration.ofDays(2));
    private static final Instant LATER_JOIN = SEALED.plus(Duration.ofDays(2));
    private static final Instant CLOSED = LATER_JOIN.plus(Duration.ofDays(2));
    private static final Instant SECOND_SEAL = CLOSED.plus(Duration.ofDays(2));

    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private TeamStorageData teams;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    private ReviewIntegrationData.Scenario scenario;
    private Workspace course;
    private long a;
    private long c;
    private UUID team;
    private long board;
    private long item;
    private UUID version;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        course = scenario.workspace();
        teams.teamMentoring(course, true);
        a = account(course, WorkspaceRole.MEMBER);
        c = account(course, WorkspaceRole.MEMBER);
        team = teams.team(course);
        join(team, a, JOINED);
        join(team, c, LATER_JOIN);
        board = teams.teamItem(course, team, "team.board");
        item = teams.item(course, "team.board", board);
        version = teams.version(course, board, a);
    }

    @Test
    void shouldListAndShowATeamReviewWithItsVersionToACurrentMember() {
        UUID review = review(SEALED, CLOSED);

        var row = only(history(a, team, 25), review);
        assertThat(row.path("contentState").asString()).isEqualTo("SHOWN");
        assertThat(Instant.parse(row.path("sealedAt").asString())).isEqualTo(SEALED);
        assertThat(row.path("reviewedVersion").path("kind").asString()).isEqualTo("SUBMITTED_VERSION");
        assertThat(row.path("reviewedVersion").path("versionId").asString()).isEqualTo(version.toString());
        assertThat(row.path("reviewedVersion").path("number").asInt()).isEqualTo(1);
        assertThat(row.path("item").path("title").asString()).isEqualTo("Cup return");
        assertThat(absent(row.path("results"))).isFalse();

        var detail = detail(a, review)
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody();
        assertThat(Objects.requireNonNull(detail).path("contentState").asString())
                .isEqualTo("SHOWN");
        assertThat(detail.path("item").path("title").asString()).isEqualTo("Cup return");
        assertThat(detail.path("reviewedVersion").path("number").asInt()).isEqualTo(1);
    }

    @Test
    void shouldListOpenReviewsFirstThenTheOthersNewestFirstToEveryCurrentMember() {
        UUID before = review(SEALED, CLOSED);
        UUID after = review(SECOND_SEAL, SECOND_SEAL);
        UUID open = openCopyOf(after);

        assertThat(readAll(a, 1)).containsExactly(open.toString(), after.toString(), before.toString());
        var first = history(a, team, 1);
        assertThat(ids(first)).containsExactly(open.toString());
        assertThat(new String(
                        Base64.getUrlDecoder().decode(first.path("nextCursor").asString()), StandardCharsets.UTF_8))
                .as("the cursor names the last review shown")
                .endsWith("|" + open);
        var all = history(a, team, 3);
        assertThat(ids(all)).containsExactly(open.toString(), after.toString(), before.toString());
        assertThat(absent(all.path("nextCursor")))
                .as("no page after the last review")
                .isTrue();
        assertThat(readAll(c, 1))
                .as("C joined after the first review sealed, and reads the team's whole history")
                .containsExactly(open.toString(), after.toString(), before.toString());
    }

    @Test
    void shouldAnswerARemovedMemberAsForAnUnknownReview() {
        UUID review = review(SEALED, CLOSED);
        var unknown = notFound(detail(a, UUID.randomUUID()));
        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, a);

        assertThat(notFound(detail(a, review))).isEqualTo(unknown);
        assertThat(notFound(historyRequest(a, team))).isEqualTo(notFound(historyRequest(a, UUID.randomUUID())));
    }

    /**
     * A proposal awaiting approval, a rejection and a withholding stay with the workspace admins: their state alone
     * would disclose a decision that the team was not shown.
     */
    @Test
    void shouldCountOnlyTheFeedbackStatesThatADeveloperMayLearnOf() {
        UUID review = review(SEALED, CLOSED);
        feedback(review, "DELIVERED", null);
        feedback(review, "AWAITING_APPROVAL", null);
        feedback(review, "REJECTED", null);
        feedback(review, "WITHHELD", "COMPOSER_WITHHELD");

        var listed = only(history(a, team, 25), review).path("feedback");
        var body = detail(a, review)
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody();
        var detailed = Objects.requireNonNull(body).path("feedback");
        for (var counts : List.of(listed, detailed)) {
            assertThat(counts.path("delivered").asInt()).isOne();
            assertThat(counts.path("rejected").asInt()).isZero();
            assertThat(counts.path("withheld").asInt()).isZero();
        }
    }

    @Test
    void shouldShowTeamReviewsToWorkspaceAdministratorsOnlyAsTeamMembers() {
        UUID review = review(SEALED, CLOSED);

        for (var role : List.of(WorkspaceRole.OWNER, WorkspaceRole.ADMIN)) {
            long staff = account(course, role);
            historyRequest(staff, team).expectStatus().isNotFound().expectBody(Void.class);
            detail(staff, review).expectStatus().isNotFound().expectBody(Void.class);

            join(team, staff, JOINED);
            assertThat(ids(history(staff, team, 25))).as(role.name()).containsExactly(review.toString());
            var detail = detail(staff, review)
                    .expectStatus()
                    .isOk()
                    .expectBody(JsonNode.class)
                    .returnResult()
                    .getResponseBody();
            assertThat(Objects.requireNonNull(detail).path("contentState").asString())
                    .as(role.name())
                    .isEqualTo("SHOWN");
        }
    }

    @Test
    void shouldAnswerEveryOtherReaderAndIdAsForAnUnknownReview() {
        UUID review = review(SEALED, CLOSED);
        UUID personal =
                reviewOf(teams.result(scenario, "PERSONAL", null, "ITEM_REVISION", item, version.toString(), a));
        long outsider = account(course, WorkspaceRole.MEMBER);
        long blocked = account(course, WorkspaceRole.MEMBER);
        join(team, blocked, JOINED);
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", blocked);
        var unknown = notFound(detail(a, UUID.randomUUID()));

        assertThat(notFound(detail(outsider, review)))
                .as("a workspace member outside the team")
                .isEqualTo(unknown);
        assertThat(notFound(detail(blocked, review))).as("a blocked account").isEqualTo(unknown);
        assertThat(notFound(detail(a, personal)))
                .as("a review that is not a team review")
                .isEqualTo(unknown);
        var unknownTeam = notFound(historyRequest(a, UUID.randomUUID()));
        assertThat(notFound(historyRequest(outsider, team)))
                .as("a workspace member outside the team")
                .isEqualTo(unknownTeam);
        assertThat(notFound(historyRequest(blocked, team)))
                .as("a blocked account")
                .isEqualTo(unknownTeam);

        // Another workspace: its member, with the ids of this one.
        var other = data.scenario();
        teams.teamMentoring(other.workspace(), true);
        long stranger = account(other.workspace(), WorkspaceRole.MEMBER);
        var foreignUnknown = notFound(detail(other.workspace(), stranger, UUID.randomUUID()));
        assertThat(notFound(detail(other.workspace(), stranger, review))).isEqualTo(foreignUnknown);
        notFound(historyRequest(other.workspace(), stranger, team));
        // And a member of both, asking in the other one.
        memberships.createMembership(other.workspace(), a, WorkspaceRole.MEMBER);
        assertThat(notFound(detail(other.workspace(), a, review))).isEqualTo(foreignUnknown);
        notFound(historyRequest(other.workspace(), a, team));
    }

    @Test
    void shouldRefuseACursorThatNamesNoTimeOfTheHistory() {
        var cursor = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(("1|+999999999-01-01T00:00:00Z|" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8));

        client.get()
                .uri(
                        "/workspaces/{slug}/team-projects/{team}/reviews?cursor={cursor}",
                        course.getWorkspaceSlug(),
                        team,
                        cursor)
                .headers(headers -> headers.setBearerAuth(bearer(a)))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    @Test
    void shouldShowAReviewWhoseVersionEndedAsEvidenceNoLongerAvailable() {
        UUID review = review(SEALED, CLOSED);
        jdbc.update("UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = ?", version);

        var row = only(history(a, team, 25), review);
        assertUnavailable(row);
        var detail = Objects.requireNonNull(detail(a, review)
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
        assertUnavailable(detail);
        assertThat(detail.path("evidence").size()).isZero();
        assertThat(Instant.parse(detail.path("sealedAt").asString())).isEqualTo(SEALED);
        assertThat(detail.path("reviewedVersion").path("number").asInt())
                .as("the review still names the version it read")
                .isEqualTo(1);
    }

    @Test
    void shouldShowAReviewWhoseVersionIsPastItsExpiryAsUnavailableBeforeTheSweepEndsIt() {
        UUID review = review(SEALED, CLOSED);
        jdbc.update("UPDATE team_item_version SET expires_at = now() - interval '1 minute' WHERE id = ?", version);

        assertUnavailable(only(history(a, team, 25), review));
    }

    @Test
    void shouldHideRestrictedAndUnownedSubmittedTitlesInHistoryAndDetail() {
        UUID restricted = review(SEALED, CLOSED);
        UUID unowned = reviewOfNewItem("team.unowned", c);
        UUID readable = reviewOfNewItem("team.board", c);
        assertThat(only(history(c, team, 25), restricted)
                        .path("item")
                        .path("title")
                        .asString())
                .isEqualTo("Cup return");

        jdbc.update("UPDATE account SET status = 'DELETING' WHERE id = ?", a);

        var page = history(c, team, 25);
        for (UUID review : List.of(restricted, unowned)) {
            assertUnavailable(only(page, review));
            assertUnavailable(readDetail(c, review));
        }
        for (var review : List.of(only(page, readable), readDetail(c, readable))) {
            assertThat(review.path("contentState").asString()).isEqualTo("SHOWN");
            assertThat(review.path("item").path("title").asString()).isEqualTo("Cup return");
        }
    }

    /**
     * Team mentoring off: the detail and the team's review history answer as for an unknown review and an unknown
     * team. The reads write and delete nothing, so turned on again both read as before.
     */
    @Test
    void shouldAnswerAsUnknownWhileTeamMentoringIsOffAndReadTheSameOnceItIsBackOn() {
        UUID review = review(SEALED, CLOSED);
        JsonNode shown = readDetail(a, review);
        JsonNode listed = history(a, team, 25);
        long stored = storedRows();

        teams.teamMentoring(course, false);

        assertThat(notFound(detail(a, review))).isEqualTo(notFound(detail(a, UUID.randomUUID())));
        assertThat(notFound(historyRequest(a, team))).isEqualTo(notFound(historyRequest(a, UUID.randomUUID())));
        assertThat(storedRows()).isEqualTo(stored);

        teams.teamMentoring(course, true);

        assertThat(readDetail(a, review)).isEqualTo(shown);
        assertThat(history(a, team, 25)).isEqualTo(listed);
    }

    /** The workspace's reviews and results. */
    private long storedRows() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT (SELECT count(*) FROM review WHERE workspace_id = ?)"
                        + " + (SELECT count(*) FROM result WHERE workspace_id = ?)",
                Long.class,
                course.getId(),
                course.getId()));
    }

    private UUID reviewOfNewItem(String kind, long submitter) {
        long source = teams.teamItem(course, team, kind);
        long reviewedItem = teams.item(course, kind, source);
        UUID submitted = teams.version(course, source, submitter);
        UUID review = reviewOf(
                teams.result(scenario, "TEAM", team, "SUBMITTED_VERSION", reviewedItem, submitted.toString(), null));
        seal(review, SEALED, CLOSED);
        return review;
    }

    private JsonNode readDetail(long reader, UUID review) {
        return Objects.requireNonNull(detail(reader, review)
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    private static void assertUnavailable(JsonNode review) {
        assertThat(review.path("contentState").asString()).isEqualTo("UNAVAILABLE");
        assertThat(review.path("practices").size()).isZero();
        assertThat(absent(review.path("results"))).isTrue();
        assertThat(review.path("coverage").size()).isZero();
        assertThat(absent(review.path("progress"))).isTrue();
        assertThat(review.path("item").path("label").asString()).isEqualTo("Team work");
        assertThat(absent(review.path("item").path("title"))).isTrue();
    }

    /** Null, or left out of the body. */
    private static boolean absent(JsonNode value) {
        return value.isMissingNode() || value.isNull();
    }

    /** Every review of the team that {@code reader} reads, page by page. */
    private List<String> readAll(long reader, int size) {
        var all = new ArrayList<String>();
        @Nullable String cursor = null;
        do {
            var page = history(reader, team, size, cursor);
            all.addAll(ids(page));
            cursor =
                    page.path("nextCursor").isString() ? page.path("nextCursor").asString() : null;
        } while (cursor != null);
        return all;
    }

    private JsonNode history(long reader, UUID teamId, int size) {
        return history(reader, teamId, size, null);
    }

    private JsonNode history(long reader, UUID teamId, int size, @Nullable String cursor) {
        return Objects.requireNonNull(client.get()
                .uri(uri -> {
                    var builder = uri.path("/workspaces/{slug}/team-projects/{team}/reviews")
                            .queryParam("size", size);
                    if (cursor != null) builder.queryParam("cursor", cursor);
                    return builder.build(course.getWorkspaceSlug(), teamId);
                })
                .headers(headers -> headers.setBearerAuth(bearer(reader)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec historyRequest(long reader, UUID teamId) {
        return historyRequest(course, reader, teamId);
    }

    private WebTestClient.ResponseSpec historyRequest(Workspace workspace, long reader, UUID teamId) {
        return client.get()
                .uri("/workspaces/{slug}/team-projects/{team}/reviews", workspace.getWorkspaceSlug(), teamId)
                .headers(headers -> headers.setBearerAuth(bearer(reader)))
                .exchange();
    }

    private WebTestClient.ResponseSpec detail(long reader, UUID review) {
        return detail(course, reader, review);
    }

    private WebTestClient.ResponseSpec detail(Workspace workspace, long reader, UUID review) {
        return client.get()
                .uri("/workspaces/{slug}/reviews/{review}", workspace.getWorkspaceSlug(), review)
                .headers(headers -> headers.setBearerAuth(bearer(reader)))
                .exchange();
    }

    /** The 404 body, which must not differ between an unknown id and one that the reader may not read. */
    private static String notFound(WebTestClient.ResponseSpec response) {
        return Objects.requireNonNull(response.expectStatus()
                        .isEqualTo(HttpStatus.NOT_FOUND)
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody())
                .replaceAll("\"(instance|requestId)\":\"[^\"]*\"", "");
    }

    private static JsonNode only(JsonNode page, UUID review) {
        for (var row : page.path("content")) if (row.path("id").asString().equals(review.toString())) return row;
        throw new AssertionError("The page does not list " + review);
    }

    private static List<String> ids(JsonNode page) {
        var ids = new ArrayList<String>();
        page.path("content").forEach(row -> ids.add(row.path("id").asString()));
        return ids;
    }

    /** One piece of feedback from the review to A, in {@code state}. */
    private void feedback(UUID review, String state, @Nullable String stopReason) {
        jdbc.update(
                "INSERT INTO feedback(id, workspace_id, review_id, person_account_id, destination, state, stop_reason,"
                        + " delivered_at) VALUES (gen_random_uuid(), ?, ?, ?, 'PRACTICE_PAGE', ?, ?, ?)",
                Objects.requireNonNull(course.getId()),
                review,
                a,
                state,
                stopReason,
                "DELIVERED".equals(state) ? Timestamp.from(CLOSED) : null);
    }

    /** A team review of the version, sealed and closed at these times. */
    private UUID review(Instant sealedAt, Instant completedAt) {
        UUID review = reviewOf(
                teams.result(scenario, "TEAM", team, "SUBMITTED_VERSION", item, version.toString(), null, sealedAt));
        seal(review, sealedAt, completedAt);
        return review;
    }

    private void seal(UUID review, Instant sealedAt, Instant completedAt) {
        jdbc.update(
                "UPDATE review SET sealed_at = ?, completed_at = ?, status = 'COMPLETE' WHERE id = ?",
                Timestamp.from(sealedAt),
                Timestamp.from(completedAt),
                review);
    }

    /** A copy of {@code review} that is still queued, with no result, seal or close. */
    private UUID openCopyOf(UUID review) {
        UUID open = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v) || jsonb_build_object(
                  'id', CAST(? AS text), 'status', 'QUEUED', 'completed_at', NULL, 'stop_reason', NULL,
                  'sealed_at', NULL))).*
                FROM review v WHERE v.id = ?
                """, open.toString(), review);
        return open;
    }

    private UUID reviewOf(UUID result) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT review_id FROM result WHERE id = ?", UUID.class, result));
    }

    private void join(UUID teamId, long account, Instant at) {
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, ?)",
                Objects.requireNonNull(course.getId()),
                teamId,
                account,
                Timestamp.from(at));
    }

    private long account(Workspace workspace, WorkspaceRole role) {
        long id = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(workspace, id, role);
        return id;
    }

    private static String bearer(long account) {
        return "mock-jwt-member-" + account;
    }
}
