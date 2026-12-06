package de.tum.cit.aet.hephaestus.practices.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamReviewObservations;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.practices.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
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
import tools.jackson.databind.json.JsonMapper;

/**
 * The observations and the comparison of a team review on its member routes (ADR 0167 decision 3; REVIEWS-CONTRACT
 * W1, W5 and W6). The team reviewed version 1 and then version 2 of one board, with one Not met observation each. A
 * is a member of the team; C is a member of the workspace only. Workspace administrators also need team membership.
 * The rows are written with SQL, because nothing writes team reviews yet; the cleanup after a withdrawal is the hourly
 * job itself.
 */
class TeamReviewOutputRoutesIntegrationTest extends BaseIntegrationTest {
    private static final Instant JOINED = Instant.parse("2026-10-01T08:00:00Z");
    private static final Instant FIRST = JOINED.plus(Duration.ofDays(2));
    private static final Instant SECOND = FIRST.plus(Duration.ofDays(4));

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

    @Autowired
    private EndedVersionResultSweeper sweeper;

    @Autowired
    private TeamReviewObservations observations;

    @Autowired
    private JsonMapper json;

    private ReviewIntegrationData.Scenario scenario;
    private Workspace course;
    private long board;
    private long item;
    private long a;
    private long c;
    private UUID team;
    private UUID v1;
    private UUID v2;
    private UUID first;
    private UUID second;
    private UUID firstReview;
    private UUID secondReview;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        course = scenario.workspace();
        a = account();
        c = account();
        team = teams.team(course);
        join(a, JOINED);
        board = teams.teamItem(course, team, "team.board");
        item = teams.item(course, "team.board", board);
        v1 = teams.version(course, board, a);
        v2 = teams.version(course, board, a);
        first = teams.resultWithProblem(scenario, "TEAM", team, "SUBMITTED_VERSION", item, v1.toString(), null, FIRST);
        second =
                teams.resultWithProblem(scenario, "TEAM", team, "SUBMITTED_VERSION", item, v2.toString(), null, SECOND);
        firstReview = reviewOf(first);
        secondReview = reviewOf(second);
        close(firstReview, FIRST);
        close(secondReview, SECOND);
        // Admission recorded version 1's observation on its pair, and the problem of version 2 against version 1's.
        pair(firstReview, first, "JUDGED");
        jdbc.update("""
                INSERT INTO problem_lineage(id, workspace_id, result_id, prior_result_id, problem_id, prior_problem_id,
                  comparison, recorded_at)
                SELECT gen_random_uuid(), n.workspace_id, n.result_id, p.result_id, n.id, p.id, 'UNCHANGED', now()
                FROM problem n JOIN problem p ON p.result_id = ? WHERE n.result_id = ?
                """, first, second);
    }

    @Test
    void shouldListTheObservationsOfAReviewToACurrentMemberOnly() {
        pair(secondReview, second, "JUDGED");

        assertThat(ids(results(a, secondReview).expectStatus().isOk())).containsExactly(second.toString());
        assertThat(notFound(results(c, secondReview)))
                .as("C is no member of the team")
                .isEqualTo(notFound(results(c, UUID.randomUUID())));
    }

    @Test
    void shouldReadDistinctAnchorsInCitationOrderThroughTheMemberRouteAndThePort() {
        var fixture = anchoredObservation(true);

        var row = memberResult(fixture);
        assertThat(row.path("summary").asString()).isEqualTo("Recorded result");
        assertThat(row.path("anchors")).isEqualTo(json.valueToTree(fixture.anchors()));

        var observed = portObservation(fixture);
        assertThat(observed.summary()).isEqualTo("Recorded result");
        assertThat(observed.anchors()).containsExactlyElementsOf(fixture.anchors());
    }

    @Test
    void shouldWithholdAnchorsAlongWithTheSummaryWhenTheSourcesMayNotBeUsed() {
        var fixture = anchoredObservation(false);

        var row = memberResult(fixture);
        assertThat(row.path("summary").isNull()).isTrue();
        assertThat(row.path("anchors")).isEqualTo(json.createArrayNode());

        var observed = portObservation(fixture);
        assertThat(observed.summary()).isNull();
        assertThat(observed.anchors()).isEmpty();
    }

    /**
     * A problem's citations name elements too: an observation whose only citations are on its problem has their
     * anchors, on the member route and at the port.
     */
    @Test
    void shouldReadTheAnchorsOfAProblemsCitationsWhenTheObservationItselfCitesNothing() {
        var capture = teams.capturedBoard(course, board, a);
        UUID version = capture.versionId();
        String problemCitations = "[%s,%s]"
                .formatted(
                        citation(version, "team.work.elements", "board", "sticky"),
                        citation(version, "team.work.supporting", "notes", "note"));
        UUID result = teams.resultWithProblemCitations(scenario, team, item, version, SECOND, problemCitations);
        UUID review = reviewOf(result);
        close(review, SECOND);
        pair(review, result, "JUDGED");
        completeCustody(review, result, true);
        var fixture = new AnchoredObservation(
                result,
                review,
                List.of(
                        new TeamReviewObservations.Anchor(version, capture.boardSnapshotId(), "sticky"),
                        new TeamReviewObservations.Anchor(version, capture.notesSnapshotId(), "note")));

        assertThat(memberResult(fixture).path("anchors")).isEqualTo(json.valueToTree(fixture.anchors()));
        assertThat(portObservation(fixture).anchors()).containsExactlyElementsOf(fixture.anchors());
    }

    /** The port that a host reads through (H1d), with the route's guard and answers. */
    @Test
    void shouldReadTheSameGuardedPageThroughThePortAndAnswerAnUnreadableReviewAsUnknown() {
        pair(secondReview, second, "JUDGED");

        var page = observations.read(id(), secondReview, a, null, 3).orElseThrow();
        assertThat(page.reviewId()).isEqualTo(secondReview);
        assertThat(page.status()).isEqualTo("COMPLETE");
        assertThat(page.evidenceAvailable()).isTrue();
        assertThat(page.observations())
                .extracting(TeamReviewObservations.Observation::observationId)
                .containsExactly(second);
        assertThat(page.observations().getFirst().outcome()).isEqualTo("NOT_MET");
        assertThat(page.nextCursor()).isNull();
        assertThat(observations.read(id(), secondReview, c, null, 3))
                .as("C is no member of the team")
                .isEmpty();
        assertThat(observations.read(id(), UUID.randomUUID(), a, null, 3)).isEmpty();
        assertThatThrownBy(() -> observations.read(id(), secondReview, a, null, 0))
                .isInstanceOf(IllegalArgumentException.class);
        int tooMany = TeamReviewObservations.MAX_PAGE_SIZE + 1;
        assertThatThrownBy(() -> observations.read(id(), secondReview, a, null, tooMany))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(observations.read(id() + 1, secondReview, a, null, 3))
                .as("another workspace")
                .isEmpty();

        jdbc.update("UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = ?", v2);
        var ended = observations.read(id(), secondReview, a, null, 3).orElseThrow();
        assertThat(ended.evidenceAvailable()).isFalse();
        assertThat(ended.observations()).isEmpty();
    }

    @Test
    void shouldShowObservationsAndComparisonsToWorkspaceAdministratorsOnlyAsTeamMembers() {
        pair(secondReview, second, "JUDGED");

        for (var role : List.of(WorkspaceRole.OWNER, WorkspaceRole.ADMIN)) {
            long staff = account(role);
            results(staff, secondReview).expectStatus().isNotFound().expectBody(Void.class);
            compareRequest(staff, secondReview, firstReview).expectStatus().isNotFound().expectBody(Void.class);

            join(staff, JOINED);
            assertThat(ids(results(staff, secondReview).expectStatus().isOk()))
                    .as(role.name())
                    .containsExactly(second.toString());
            assertThat(compare(staff, secondReview).path("comparison").asString())
                    .as(role.name())
                    .isEqualTo("COMPARABLE");
        }
    }

    /**
     * A proposal awaiting approval, a rejection and a withholding stay with the workspace admins. Feedback rests on an
     * observation about a person, which a team review's own observation is not, so this review's observation names A.
     */
    @Test
    void shouldCountOnlyTheFeedbackStatesThatADeveloperMayLearnOf() {
        UUID observed =
                teams.resultWithProblem(scenario, "TEAM", team, "SUBMITTED_VERSION", item, v2.toString(), a, SECOND);
        UUID review = reviewOf(observed);
        close(review, SECOND);
        pair(review, observed, "JUDGED");
        feedback(observed, "DELIVERED", null);
        feedback(observed, "REJECTED", null);
        feedback(observed, "WITHHELD", "COMPOSER_WITHHELD");

        var page = Objects.requireNonNull(results(a, review)
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
        var counts = page.path("content").get(0).path("feedback");
        assertThat(counts.path("delivered").asInt()).isOne();
        assertThat(counts.path("rejected").asInt()).isZero();
        assertThat(counts.path("withheld").asInt()).isZero();
    }

    @Test
    void shouldListAReusedObservationWithTheReviewThatReusedIt() {
        // The later review reuses version 1's observation for its pair instead of recording its own.
        pair(secondReview, first, "REUSED");

        assertThat(ids(results(a, secondReview).expectStatus().isOk())).containsExactly(first.toString());
    }

    @Test
    void shouldAnswerGoneOnceTheReviewedVersionEnded() {
        pair(secondReview, second, "JUDGED");
        jdbc.update("UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = ?", v2);

        var body = results(a, secondReview)
                .expectStatus()
                .isEqualTo(HttpStatus.GONE)
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        assertThat(body).contains("Evidence no longer available").doesNotContain("withdraw");
    }

    @Test
    void shouldCompareAReviewWithItsBaselineProblemByProblem() {
        pair(secondReview, second, "JUDGED");
        var comparison = compare(a, secondReview);

        assertThat(comparison.path("reviewId").asString()).isEqualTo(secondReview.toString());
        assertThat(comparison.path("baselineReviewId").asString()).isEqualTo(firstReview.toString());
        assertThat(comparison.path("comparison").asString()).isEqualTo("COMPARABLE");
        assertThat(comparison.path("problems").size()).isEqualTo(1);
        var change = comparison.path("problems").get(0);
        assertThat(change.path("state").asString()).isEqualTo("UNCHANGED");
        assertThat(change.path("problem").path("resultId").asString()).isEqualTo(second.toString());
        assertThat(change.path("priorProblemId").isString()).isTrue();
    }

    @Test
    void shouldReadFirstReviewWhenThereIsNoEarlierClosedReview() {
        var comparison = compare(a, firstReview);

        assertThat(comparison.path("reviewId").asString()).isEqualTo(firstReview.toString());
        assertThat(comparison.path("comparison").asString()).isEqualTo("FIRST_REVIEW");
        assertThat(comparison.path("baselineReviewId").isNull()).isTrue();
        assertThat(comparison.path("problems").isArray()).isTrue();
        assertThat(comparison.path("problems").size()).isZero();
    }

    @Test
    void shouldAnswerAnOutsiderAsUnknown() {
        pair(secondReview, second, "JUDGED");
        assertThat(notFound(compareRequest(c, secondReview)))
                .as("C is no member of the team")
                .isEqualTo(notFound(compareRequest(c, UUID.randomUUID())));
    }

    @Test
    void shouldReadNotComparableWhenAnOpenReviewHasNoEarlierClosedReview() {
        // A request before the first closed review, still queued.
        UUID open = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v) || jsonb_build_object(
              'id', CAST(? AS text), 'status', 'QUEUED', 'completed_at', NULL, 'stop_reason', NULL,
              'sealed_at', NULL, 'ordered_at', CAST(? AS text)))).*
            FROM review v WHERE v.id = ?
            """, open.toString(), FIRST.minus(Duration.ofDays(1)).toString(), firstReview);

        var comparison = compare(a, open);
        assertThat(comparison.path("reviewId").asString()).isEqualTo(open.toString());
        assertThat(comparison.path("baselineReviewId").isNull()).isTrue();
        assertNotComparable(comparison);
    }

    @Test
    void shouldReadNotComparableOnceTheReviewedVersionEnded() {
        pair(secondReview, second, "JUDGED");
        jdbc.update("UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = ?", v2);

        assertNotComparable(compare(a, secondReview));
    }

    /** A member of both workspaces asks in the other one, with this workspace's ids. */
    @Test
    void shouldAnswerAReviewOfAnotherWorkspaceAsUnknown() {
        pair(secondReview, second, "JUDGED");
        var other = data.scenario().workspace();
        memberships.createMembership(other, a, WorkspaceRole.MEMBER);

        assertThat(notFound(results(other, a, secondReview))).isEqualTo(notFound(results(other, a, UUID.randomUUID())));
        assertThat(notFound(compareRequest(other, a, secondReview)))
                .isEqualTo(notFound(compareRequest(other, a, UUID.randomUUID())));
    }

    @Test
    void shouldRefuseACursorThatNamesNoTimeOfTheObservations() {
        pair(secondReview, second, "JUDGED");
        var cursor = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(("+999999999-01-01T00:00:00Z|" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8));

        client.get()
                .uri(
                        "/workspaces/{slug}/reviews/{review}/results?cursor={cursor}",
                        course.getWorkspaceSlug(),
                        secondReview,
                        cursor)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + a))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    /** The W6 test (REVIEWS-CONTRACT § Withdrawal): the state comes from the version, never from missing rows. */
    @Test
    void shouldReadNotComparableOnceTheBaselineVersionEndedAlsoAfterTheJobDeletedItsResults() {
        pair(secondReview, second, "JUDGED");
        assertThat(compare(a, secondReview).path("comparison").asString()).isEqualTo("COMPARABLE");
        jdbc.update("UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = ?", v1);
        assertNotComparable(compare(a, firstReview));
        assertNotComparable(compare(a, secondReview));

        sweeper.sweepNow();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM result WHERE id = ?", Long.class, first))
                .as("the job deleted version 1's observation")
                .isZero();
        assertNotComparable(compare(a, firstReview));
        var comparison = compare(a, secondReview);
        assertThat(comparison.path("baselineReviewId").asString()).isEqualTo(firstReview.toString());
        assertNotComparable(comparison);
        assertThat(ids(results(a, secondReview).expectStatus().isOk()))
                .as("version 2's observations are unchanged")
                .containsExactly(second.toString());
    }

    private static void assertNotComparable(JsonNode comparison) {
        assertThat(comparison.path("comparison").asString()).isEqualTo("NOT_COMPARABLE");
        assertThat(comparison.path("problems").size()).isZero();
    }

    private AnchoredObservation anchoredObservation(boolean completeCustody) {
        var capture = teams.capturedBoard(course, board, a);
        UUID version = capture.versionId();
        String sticky = citation(version, "team.work.elements", "board", "sticky");
        String note = citation(version, "team.work.supporting", "notes", "note");
        String unresolved = citation(version, "team.work.supporting", "unknown", "note");
        String evidence = """
                {"citations":[%s,%s,%s,{"sourceKind":"team.work.elements"},%s,
                  {"sourceKind":"team.work.elements","anchor":{
                    "versionId":"not-a-version","snapshotKey":"board","elementId":"sticky"}}]}
                """.formatted(sticky, unresolved, note, sticky);
        UUID result = teams.resultWithEvidence(scenario, team, item, version, SECOND, evidence);
        UUID review = reviewOf(result);
        close(review, SECOND);
        pair(review, result, "JUDGED");
        completeCustody(review, result, completeCustody);
        return new AnchoredObservation(
                result,
                review,
                List.of(
                        new TeamReviewObservations.Anchor(version, capture.boardSnapshotId(), "sticky"),
                        new TeamReviewObservations.Anchor(version, capture.notesSnapshotId(), "note")));
    }

    /** Records whether the review read every source of the observation, which the delivery gate checks. */
    private void completeCustody(UUID review, UUID result, boolean complete) {
        jdbc.update("""
                UPDATE review_item
                SET detail = jsonb_set(detail, '{custody}', jsonb_build_object(
                  'complete', CAST(? AS boolean), 'refused', false, 'repositoryIds', '[]'::jsonb,
                  'sourceJobIds', '[]'::jsonb))
                WHERE workspace_id = ? AND review_id = ? AND result_id = ?
                """, complete, id(), review, result);
    }

    private static String citation(UUID version, String sourceKind, String snapshotKey, String elementId) {
        return """
                {"sourceKind":"%s","anchor":{"versionId":"%s","snapshotKey":"%s","elementId":"%s",
                  "kind":"note","labelAtCapture":"Cups"}}
                """.formatted(sourceKind, version, snapshotKey, elementId);
    }

    private JsonNode memberResult(AnchoredObservation fixture) {
        var page = Objects.requireNonNull(results(a, fixture.reviewId())
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
        for (var row : page.path("content"))
            if (row.path("id").asString().equals(fixture.resultId().toString())) return row;
        throw new AssertionError("Missing observation " + fixture.resultId());
    }

    private TeamReviewObservations.Observation portObservation(AnchoredObservation fixture) {
        return observations.read(id(), fixture.reviewId(), a, null, 3).orElseThrow().observations().stream()
                .filter(row -> row.observationId().equals(fixture.resultId()))
                .findFirst()
                .orElseThrow();
    }

    private record AnchoredObservation(UUID resultId, UUID reviewId, List<TeamReviewObservations.Anchor> anchors) {}

    private WebTestClient.ResponseSpec results(long reader, UUID review) {
        return results(course, reader, review);
    }

    private WebTestClient.ResponseSpec results(Workspace workspace, long reader, UUID review) {
        return client.get()
                .uri("/workspaces/{slug}/reviews/{review}/results", workspace.getWorkspaceSlug(), review)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + reader))
                .exchange();
    }

    private WebTestClient.ResponseSpec compareRequest(long reader, UUID review) {
        return compareRequest(course, reader, review);
    }

    private WebTestClient.ResponseSpec compareRequest(Workspace workspace, long reader, UUID review) {
        return client.get()
                .uri("/workspaces/{slug}/reviews/{review}/compare", workspace.getWorkspaceSlug(), review)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + reader))
                .exchange();
    }

    private JsonNode compare(long reader, UUID review) {
        return Objects.requireNonNull(compareRequest(reader, review)
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    private static List<String> ids(WebTestClient.ResponseSpec response) {
        var page = Objects.requireNonNull(
                response.expectBody(JsonNode.class).returnResult().getResponseBody());
        var ids = new ArrayList<String>();
        page.path("content").forEach(row -> ids.add(row.path("id").asString()));
        return ids;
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

    private UUID reviewOf(UUID result) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT review_id FROM result WHERE id = ?", UUID.class, result));
    }

    private void close(UUID review, Instant at) {
        jdbc.update(
                "UPDATE review SET sealed_at = ?, completed_at = ?, status = 'COMPLETE' WHERE id = ?",
                Timestamp.from(at),
                Timestamp.from(at),
                review);
    }

    /** One piece of feedback to A that rests on {@code result}, in {@code state}. */
    private void feedback(UUID result, String state, @Nullable String stopReason) {
        UUID feedback = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO feedback(id, workspace_id, review_id, person_account_id, destination, state, stop_reason,"
                        + " delivered_at) VALUES (?, ?, ?, ?, 'PRACTICE_PAGE', ?, ?, ?)",
                feedback,
                id(),
                reviewOf(result),
                a,
                state,
                stopReason,
                "DELIVERED".equals(state) ? Timestamp.from(SECOND) : null);
        jdbc.update(
                "INSERT INTO feedback_basis(id, workspace_id, feedback_id, result_id, person_account_id, ordinal)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, ?, 0)",
                id(),
                feedback,
                result,
                a);
    }

    /** The observation that the review's one pair holds, as admission or reuse records it. */
    private void pair(UUID review, UUID result, String state) {
        assertThat(jdbc.update(
                        "UPDATE review_item SET result_id = ?, state = ? WHERE review_id = ?", result, state, review))
                .isOne();
    }

    private void join(long account, Instant at) {
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, ?)",
                Objects.requireNonNull(course.getId()),
                team,
                account,
                Timestamp.from(at));
    }

    private long account() {
        return account(WorkspaceRole.MEMBER);
    }

    private long account(WorkspaceRole role) {
        long id = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(course, id, role);
        return id;
    }

    private long id() {
        return Objects.requireNonNull(course.getId());
    }
}
