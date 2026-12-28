package de.tum.cit.aet.hephaestus.reviews.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.spi.TeamReviewObservations;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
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
    /** The stored label of each cited element; the citations' own label at capture is another text. */
    private static final String LABEL = "Who returns the mugs";

    /** Every workspace table that a review read could touch: the review, its output, feedback and the audit logs. */
    private static final List<String> REVIEW_READ_STATE = List.of(
            "review",
            "review_batch",
            "review_practice",
            "review_item",
            "result",
            "team_result",
            "problem",
            "problem_lineage",
            "membership",
            "conversation",
            "team_thread",
            "feedback",
            "text_source",
            "feedback_copy",
            "feedback_decision",
            "feedback_response",
            "agent_action",
            "feedback_thread_resolution",
            "thread_message",
            "review_feedback",
            "result_mark",
            "config_audit_event",
            "auth_event");

    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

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
        teams.teamMentoring(course, true);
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
    void shouldShowAStoredObservationOnlyAfterTheTeamReviewEnds() {
        var observation = teams.openResult(scenario, team, item, v2.toString());
        var review = reviewOf(observation);
        pair(review, observation, "JUDGED");

        var page = memberResults(review);
        assertThat(page.path("content").isArray()).isTrue();
        assertThat(page.path("content")).isEmpty();
        assertThat(page.hasNonNull("nextCursor")).isFalse();

        close(review, Instant.now());
        assertThat(ids(results(a, review).expectStatus().isOk())).containsExactly(observation.toString());
    }

    @Test
    void shouldShowOnlyPracticesThatGiveFeedbackOnMemberRoutes() {
        pair(secondReview, second, "JUDGED");
        long staff = account(WorkspaceRole.ADMIN);
        join(staff, JOINED);
        var path = "/reviews/" + secondReview;
        assertThat(json.readTree(okBody(path)).path("practices").size()).isOne();
        assertThat(ids(results(a, secondReview).expectStatus().isOk())).containsExactly(second.toString());
        jdbc.update(
                "UPDATE practice SET feedback_mode='OFF' WHERE id=?",
                scenario.practice().getId());

        var member = json.readTree(okBody(path));
        assertThat(member.path("practices")).isEmpty();
        assertThat(member.path("live").path("practices")).isEmpty();
        assertThat(member.hasNonNull("results")).isFalse();
        assertThat(member.path("coverage")).isEmpty();
        assertThat(json.readTree(okBody("/team-projects/" + team + path + "/coverage"))
                        .path("practices"))
                .isEmpty();
        assertThat(ids(results(a, secondReview).expectStatus().isOk())).isEmpty();
        assertThat(staffResults(staff, secondReview)).contains(second.toString());
        assertThat(json.readTree(staffBody(staff, "/practices" + path))
                        .path("live")
                        .path("practices")
                        .size())
                .isOne();
        jdbc.update(
                "UPDATE practice SET feedback_mode='AUTOMATIC' WHERE id=?",
                scenario.practice().getId());
        assertThat(ids(results(a, secondReview).expectStatus().isOk())).containsExactly(second.toString());
    }

    @Test
    void shouldReadDistinctAnchorsInCitationOrderThroughTheMemberRouteAndThePort() {
        var fixture = anchoredObservation(true);

        var row = memberResult(fixture);
        assertThat(row.path("summary").asString()).isEqualTo("Recorded result");
        assertThat(row.path("anchors")).isEqualTo(wire(fixture, LABEL));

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

    @Test
    void shouldDistinguishWithheldAndMissingSummariesOnBothResultLists() {
        var withheld = anchoredObservation(false);
        var withoutSummary = anchoredObservation(false);
        var permitted = anchoredObservation(true);
        // The new-write guard refuses version zero. Only migration creates these history rows.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            assertThat(jdbc.update(
                            "UPDATE result SET evidence_version = 0, summary = NULL WHERE workspace_id = ? AND id = ?",
                            id(),
                            withoutSummary.resultId()))
                    .isOne();
        });
        long staff = account(WorkspaceRole.ADMIN);
        join(staff, JOINED);

        assertSummaryOnBothResultLists(staff, withheld.reviewId(), withheld.resultId(), true, null);
        assertSummaryOnBothResultLists(staff, withoutSummary.reviewId(), withoutSummary.resultId(), false, null);
        assertSummaryOnBothResultLists(staff, permitted.reviewId(), permitted.resultId(), false, "Recorded result");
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
                        new TeamReviewObservations.Anchor(version, capture.notesSnapshotId(), "note")),
                number(version));

        assertThat(memberResult(fixture).path("anchors")).isEqualTo(wire(fixture, "Cups"));
        assertThat(portObservation(fixture).anchors()).containsExactlyElementsOf(fixture.anchors());
    }

    /**
     * A later review that reuses an observation stays readable after the version that the observation cites ends. An
     * expiry date passes without a write, so until the hourly job ends the version its element rows are still stored.
     * The anchors then keep their version's number and name no label.
     */
    @Test
    void shouldNameNoLabelButTheVersionNumberOnceAReusedObservationsVersionIsPastItsExpiryDate() {
        var reused = reusedBySecondReview();
        UUID cited = reused.anchors().getFirst().versionId();
        assertThat(jdbc.update(
                        "UPDATE team_item_version SET expires_at = now() - interval '1 minute' WHERE id = ?", cited))
                .isOne();

        assertThat(memberBody(secondReview)).contains("\"label\":null").doesNotContain(LABEL);
        assertThat(memberResult(reused).path("anchors"))
                .as("the same anchors, with their version's number and no label")
                .isEqualTo(wire(reused, null));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM team_element e JOIN team_snapshot s ON s.id = e.snapshot_id"
                                + " WHERE s.version_id = ? AND e.label = ?",
                        Long.class,
                        cited,
                        LABEL))
                .as("the element rows are still stored")
                .isEqualTo(2L);
    }

    /**
     * A withdrawal deletes the version's snapshots. The reused observation keeps each cited place as an anchor with its
     * version's number, and with no snapshot and no label, so the reader sees that it is no longer available.
     */
    @Test
    void shouldKeepEachCitedPlaceWithoutSnapshotOrLabelOnceAReusedObservationsVersionIsWithdrawn() {
        var reused = reusedBySecondReview();
        UUID cited = reused.anchors().getFirst().versionId();
        assertThat(jdbc.update("UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = ?", cited))
                .isOne();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM team_snapshot WHERE version_id = ?", Long.class, cited))
                .as("the withdrawal deleted the snapshots")
                .isZero();

        assertThat(memberBody(secondReview)).contains("\"snapshotId\":null").doesNotContain(LABEL);
        assertThat(memberResult(reused).path("anchors")).isEqualTo(wire(gone(reused), null));
        assertThat(portObservation(reused).anchors())
                .containsExactlyElementsOf(gone(reused).anchors());
    }

    /** An anchor needs its version's number: one that names a version that the workspace does not store is dropped. */
    @Test
    void shouldDropAnAnchorWhoseVersionHasNoNumber() {
        UUID unknown = UUID.randomUUID();
        String evidence = "{\"citations\":[%s]}".formatted(citation(unknown, "team.work.elements", "board", "sticky"));
        UUID result = teams.resultWithEvidence(scenario, team, item, unknown, SECOND, evidence);
        UUID review = reviewOf(result);
        close(review, SECOND);
        pair(review, result, "JUDGED");
        completeCustody(review, result, true);
        pair(secondReview, result, "REUSED");
        completeCustody(secondReview, result, true);

        var row = memberResult(new AnchoredObservation(result, secondReview, List.of(), 0));
        assertThat(row.path("summary").asString())
                .as("the sources may be used, so only the number drops the anchor")
                .isEqualTo("Recorded result");
        assertThat(row.path("anchors")).isEqualTo(json.createArrayNode());
    }

    /** An anchored observation that the second review reuses, as the member route first reads it. */
    private AnchoredObservation reusedBySecondReview() {
        var fixture = anchoredObservation(true);
        pair(secondReview, fixture.resultId(), "REUSED");
        completeCustody(secondReview, fixture.resultId(), true);
        var reused =
                new AnchoredObservation(fixture.resultId(), secondReview, fixture.anchors(), fixture.versionNumber());
        assertThat(memberResult(reused).path("anchors")).isEqualTo(wire(reused, LABEL));
        return reused;
    }

    private String memberBody(UUID review) {
        return Objects.requireNonNull(results(a, review)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

    /**
     * Once the team is removed, no route that an administrator reads names an anchor's label, whether or not staff
     * read the team's content while it stood. The member reads it before the removal.
     */
    @Test
    void shouldShowNoLabelToAnAdministratorOnceTheTeamIsRemoved() {
        var fixture = anchoredObservation(true);
        long staff = account(WorkspaceRole.ADMIN);
        assertThat(memberBody(fixture.reviewId()))
                .as("a member of the standing team")
                .contains(LABEL);

        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", team);

        assertThat(staffResults(staff, fixture.reviewId()))
                .doesNotContain(LABEL)
                .doesNotContain("\"anchors\"");
        assertThat(staffBody(staff, "/practices/reviews?size=100")).doesNotContain(LABEL);
        for (long reader : List.of(staff, a))
            assertThat(results(reader, fixture.reviewId())
                            .expectStatus()
                            .is4xxClientError()
                            .expectBody(String.class)
                            .returnResult()
                            .getResponseBody())
                    .doesNotContain(LABEL);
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
            compareRequest(staff, secondReview).expectStatus().isNotFound().expectBody(Void.class);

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

    private enum ReviewRead {
        TEAM_RESULTS,
        TEAM_COMPARE,
        TEAM_HISTORY,
        TEAM_DETAIL,
        TEAM_COVERAGE,
        STAFF_RESULTS,
        STAFF_RESULT,
        STAFF_PROBLEMS,
        STAFF_PROBLEM,
        STAFF_MARKS,
        STAFF_LINEAGE
    }

    /**
     * A read of a team review writes nothing, for a member of the team and for staff who are members too. The member
     * is refused on the staff routes, and the refusal writes nothing either.
     */
    @ParameterizedTest
    @EnumSource(ReviewRead.class)
    void shouldLeaveReviewRowsUnchangedWhenReading(ReviewRead route) {
        pair(secondReview, second, "JUDGED");
        long staff = account(WorkspaceRole.ADMIN);
        join(staff, JOINED);
        for (long reader : List.of(a, staff)) {
            jdbc.update("""
                    INSERT INTO conversation (id, workspace_id, account_id, created_at, last_activity_at)
                    VALUES (gen_random_uuid(), ?, ?, now(), now())
                    """, id(), reader);
        }
        var delivered = teams.resultWithProblem(
                scenario, "TEAM", team, "SUBMITTED_VERSION", item, v1.toString(), a, FIRST.minusSeconds(1));
        feedback(delivered, "DELIVERED", null);
        jdbc.update("""
                INSERT INTO result_mark (id, workspace_id, result_id, kind, reason, created_by_id)
                VALUES (gen_random_uuid(), ?, ?, 'ACCEPTED', 'Known tradeoff', ?)
                """, id(), second, staff);

        var staffPath = "/practices/reviews";
        var path = switch (route) {
            case TEAM_RESULTS, TEAM_COMPARE, TEAM_HISTORY, TEAM_DETAIL, TEAM_COVERAGE ->
                memberPath(route, team, secondReview);
            case STAFF_RESULTS -> staffPath + "/results?reviewId=" + secondReview;
            case STAFF_RESULT -> staffPath + "/results/" + second;
            case STAFF_PROBLEMS -> staffPath + "/problems?openOnly=false&resultId=" + second;
            case STAFF_PROBLEM -> staffPath + "/problems/" + teams.problemOf(second);
            case STAFF_MARKS -> staffPath + "/results/" + second + "/marks";
            case STAFF_LINEAGE -> staffPath + "/lineage?kind=RESULT&resultId=" + second;
        };
        var before = reviewReadState();
        var memberStatus = path.startsWith(staffPath) ? HttpStatus.FORBIDDEN : HttpStatus.OK;
        read(a, path).expectStatus().isEqualTo(memberStatus).expectBody(Void.class);
        assertThat(reviewReadState()).as("after a team member reads %s", route).isEqualTo(before);

        read(staff, path).expectStatus().isOk().expectBody(Void.class);
        assertThat(reviewReadState()).as("after staff read %s", route).isEqualTo(before);
    }

    /**
     * Team mentoring off: each member route of a team review answers as for an unknown review or team, and the read
     * writes and deletes nothing. Turned on again, each route answers with the same body as before.
     */
    @ParameterizedTest
    @EnumSource(
            value = ReviewRead.class,
            names = {"TEAM_RESULTS", "TEAM_COMPARE", "TEAM_HISTORY", "TEAM_DETAIL", "TEAM_COVERAGE"})
    void shouldAnswerAsUnknownWhileTeamMentoringIsOffAndReadTheSameOnceItIsBackOn(ReviewRead route) {
        pair(secondReview, second, "JUDGED");
        var path = memberPath(route, team, secondReview);
        var shown = okBody(path);
        var before = reviewReadState();

        teams.teamMentoring(course, false);

        assertThat(notFound(read(a, path)))
                .as(route.name())
                .isEqualTo(notFound(read(a, memberPath(route, UUID.randomUUID(), UUID.randomUUID()))));
        assertThat(reviewReadState())
                .as("after reads while team mentoring is off")
                .isEqualTo(before);

        teams.teamMentoring(course, true);

        assertThat(okBody(path)).as(route.name()).isEqualTo(shown);
    }

    /** The path of a member route of a team review. */
    private static String memberPath(ReviewRead route, UUID teamId, UUID reviewId) {
        var teamPath = "/team-projects/" + teamId + "/reviews";
        return switch (route) {
            case TEAM_RESULTS -> "/reviews/" + reviewId + "/results?size=1";
            case TEAM_COMPARE -> "/reviews/" + reviewId + "/compare";
            case TEAM_HISTORY -> teamPath + "?size=1";
            case TEAM_DETAIL -> "/reviews/" + reviewId;
            case TEAM_COVERAGE -> teamPath + "/" + reviewId + "/coverage";
            default -> throw new IllegalArgumentException("No member route: " + route);
        };
    }

    private String okBody(String path) {
        return Objects.requireNonNull(read(a, path)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

    private List<String> reviewReadState() {
        var state = new ArrayList<String>();
        // The application's role does not see the rows of an owner that is not bound.
        var owner = PostgreSQLTestContainer.ownerJdbc();
        for (var table : REVIEW_READ_STATE) {
            state.addAll(owner.queryForList(
                    "SELECT '" + table + " ' || to_jsonb(t)::text FROM " + table
                            + " t WHERE workspace_id = ? ORDER BY 1",
                    String.class,
                    id()));
        }
        return state;
    }

    private WebTestClient.ResponseSpec read(long reader, String path) {
        return client.get()
                .uri("/workspaces/" + course.getWorkspaceSlug() + path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + reader))
                .exchange();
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
        jdbc.update(
                "UPDATE practice SET feedback_mode='OFF' WHERE id=?",
                scenario.practice().getId());
        assertNotComparable(compare(a, secondReview));
    }

    /** Releases before the comparison across methods linked no results of two methods: nothing says how they compare. */
    @Test
    void shouldReadNotComparableWhenNoRowLinksStoredResultsOfTwoMethods() {
        pair(secondReview, second, "JUDGED");
        otherModel(secondReview);
        jdbc.update("DELETE FROM problem_lineage WHERE result_id = ?", second);

        var comparison = compare(a, secondReview);

        assertThat(comparison.path("baselineReviewId").asString()).isEqualTo(firstReview.toString());
        assertNotComparable(comparison);
    }

    @Test
    void shouldCompareReviewsOfTwoMethodsWhenARowLinksTheirResults() {
        pair(secondReview, second, "JUDGED");
        otherModel(secondReview);

        var comparison = compare(a, secondReview);

        assertThat(comparison.path("comparison").asString()).isEqualTo("COMPARABLE");
        assertThat(comparison.path("problems"))
                .singleElement()
                .satisfies(change -> assertThat(change.path("state").asString()).isEqualTo("UNCHANGED"));
    }

    /** Measures the review with a method that asks for no model. */
    private void otherModel(UUID review) {
        assertThat(jdbc.update("""
                        UPDATE review_practice SET method = jsonb_build_object('epoch', 1, 'models', '[]'::jsonb,
                          'modelDigest', review_model_digest('[]'::jsonb)) WHERE review_id = ?
                        """, review)).isOne();
    }

    @Test
    void shouldDistinguishProofOfRemovalAfterAMethodChange() {
        pair(secondReview, second, "JUDGED");
        jdbc.update("UPDATE problem_lineage SET comparison = 'ABSENT', problem_id = NULL WHERE result_id = ?", second);
        assertThat(compare(a, secondReview)
                        .path("problems")
                        .get(0)
                        .path("checkChanged")
                        .asBoolean(true))
                .isFalse();
        otherModel(secondReview);
        assertThat(compare(a, secondReview)
                        .path("problems")
                        .get(0)
                        .path("checkChanged")
                        .asBoolean())
                .isTrue();
    }

    @Test
    void shouldDistinguishProofOfRemovalAfterAChangedQuestion(@Autowired PracticeVersionService versions) {
        pair(secondReview, second, "JUDGED");
        var practice = scenario.practice();
        var original = practice.getCurrentVersion();
        var changed = versions.append(
                practice,
                DefinitionTestFixtures.withCriteria(
                        versions.definitionOf(original), "Read the labels on the board too."),
                null);
        // Model a published correction. It keeps the expectation even when the question changes.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update(
                    "UPDATE practice_version SET meaning_key=? WHERE workspace_id=? AND id=?",
                    original.getMeaningKey(),
                    course.getId(),
                    changed.getId());
            jdbc.update(
                    "UPDATE result SET practice_version_id=? WHERE workspace_id=? AND id=?",
                    changed.getId(),
                    course.getId(),
                    second);
            jdbc.update(
                    "UPDATE problem_lineage SET comparison='ABSENT', problem_id=NULL WHERE workspace_id=? AND result_id=?",
                    course.getId(),
                    second);
        });
        assertThat(compare(a, secondReview)
                        .path("problems")
                        .get(0)
                        .path("checkChanged")
                        .asBoolean())
                .isTrue();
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
        teams.teamMentoring(other, true);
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
        var capture = teams.capturedBoard(course, board, a, LABEL);
        UUID version = capture.versionId();
        String sticky = citation(version, "team.work.elements", "board", "sticky");
        String note = citation(version, "team.work.supporting", "notes", "note");
        String evidence = """
                {"citations":[%s,%s,{"sourceKind":"team.work.elements"},%s,
                  {"sourceKind":"team.work.elements","anchor":{
                    "versionId":"not-a-version","snapshotKey":"board","elementId":"sticky"}}]}
                """.formatted(sticky, note, sticky);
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
                        new TeamReviewObservations.Anchor(version, capture.notesSnapshotId(), "note")),
                number(version));
    }

    /** The version's number in its item, as its row stores it. */
    private int number(UUID version) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT sequence_number FROM team_item_version WHERE id = ?", Integer.class, version));
    }

    /** The anchors of {@code fixture} as the member route writes them, each with {@code label}. */
    private JsonNode wire(AnchoredObservation fixture, @Nullable String label) {
        var anchors = json.createArrayNode();
        for (var anchor : fixture.anchors()) {
            var snapshot = anchor.snapshotId();
            anchors.addObject()
                    .put("versionId", anchor.versionId().toString())
                    .put("snapshotId", snapshot == null ? null : snapshot.toString())
                    .put("elementId", anchor.elementId())
                    .put("label", label)
                    .put("versionNumber", fixture.versionNumber());
        }
        return anchors;
    }

    /** The anchors of {@code fixture} once their snapshots are gone. */
    private static AnchoredObservation gone(AnchoredObservation fixture) {
        return new AnchoredObservation(
                fixture.resultId(),
                fixture.reviewId(),
                fixture.anchors().stream()
                        .map(anchor -> new TeamReviewObservations.Anchor(anchor.versionId(), null, anchor.elementId()))
                        .toList(),
                fixture.versionNumber());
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
        return resultRow(memberResults(fixture.reviewId()), fixture.resultId());
    }

    private JsonNode memberResults(UUID reviewId) {
        return Objects.requireNonNull(results(a, reviewId)
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    private static JsonNode resultRow(JsonNode page, UUID resultId) {
        for (var row : page.path("content")) if (row.path("id").asString().equals(resultId.toString())) return row;
        throw new AssertionError("Missing observation " + resultId);
    }

    private void assertSummaryOnBothResultLists(
            long staff, UUID reviewId, UUID resultId, boolean withheld, @Nullable String summary) {
        var memberRow = resultRow(memberResults(reviewId), resultId);
        var staffRow = resultRow(json.readTree(staffResults(staff, reviewId)), resultId);
        for (var row : List.of(memberRow, staffRow)) {
            assertThat(row.path("withheld").isBoolean()).isTrue();
            assertThat(row.path("withheld").asBoolean()).isEqualTo(withheld);
            if (summary == null) {
                assertThat(row.path("summary").isNull()).isTrue();
            } else {
                assertThat(row.path("summary").asString()).isEqualTo(summary);
            }
        }
    }

    private TeamReviewObservations.Observation portObservation(AnchoredObservation fixture) {
        return observations.read(id(), fixture.reviewId(), a, null, 3).orElseThrow().observations().stream()
                .filter(row -> row.observationId().equals(fixture.resultId()))
                .findFirst()
                .orElseThrow();
    }

    private record AnchoredObservation(
            UUID resultId, UUID reviewId, List<TeamReviewObservations.Anchor> anchors, int versionNumber) {}

    /** The staff list of the review's results, as text. */
    private String staffResults(long staff, UUID review) {
        return staffBody(staff, "/practices/reviews/results?size=100&reviewId=" + review);
    }

    private String staffBody(long staff, String path) {
        return Objects.requireNonNull(client.get()
                .uri("/workspaces/" + course.getWorkspaceSlug() + path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + staff))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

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
                "INSERT INTO text_source(id, workspace_id, feedback_id, result_id, person_account_id, ordinal)"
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
