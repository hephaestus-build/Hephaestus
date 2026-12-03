package de.tum.cit.aet.hephaestus.practices.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.evidence.ElementAnchor;
import de.tum.cit.aet.hephaestus.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.integration.core.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamReader;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamReviewObservations;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.practices.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.practices.spi.CitationProof;
import de.tum.cit.aet.hephaestus.practices.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.practices.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.practices.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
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
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;

/**
 * The observations and the comparison of a team review on its member routes (ADR 0167 decision 3; REVIEWS-CONTRACT
 * W1, W5 and W6). The team reviewed version 1 and then version 2 of one board, with one Not met observation each. A
 * is a member of the team; C is a member of the workspace only. Course staff, a workspace owner or admin, read as A.
 * The rows are written with SQL, because nothing writes team reviews yet; the cleanup after a withdrawal is the hourly
 * job itself.
 */
class TeamReviewOutputRoutesIntegrationTest extends BaseIntegrationTest {
    private static final Instant JOINED = Instant.parse("2026-10-01T08:00:00Z");
    private static final Instant FIRST = JOINED.plus(Duration.ofDays(2));
    private static final Instant SECOND = FIRST.plus(Duration.ofDays(4));

    private static final List<String> REVIEW_READ_STATE = List.of(
            "review",
            "review_batch",
            "review_practice",
            "review_item",
            "review_job",
            "result",
            "problem",
            "problem_lineage",
            "membership",
            "conversation",
            "team_thread",
            "feedback",
            "feedback_basis",
            "feedback_copy",
            "feedback_decision",
            "feedback_response",
            "feedback_send",
            "feedback_thread_resolution",
            "team_feedback",
            "result_mark",
            "config_audit_event",
            "auth_event");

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
    private ContentAudienceGuard audience;

    @MockitoSpyBean
    private EvidenceAuthorization evidence;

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
        sameProblem(first, second);
    }

    private void sameProblem(UUID prior, UUID current) {
        jdbc.update("""
                INSERT INTO problem_lineage(id, workspace_id, result_id, prior_result_id, problem_id, prior_problem_id,
                  comparison, recorded_at)
                SELECT gen_random_uuid(), n.workspace_id, n.result_id, p.result_id, n.id, p.id, 'UNCHANGED', now()
                FROM problem n JOIN problem p ON p.result_id = ? WHERE n.result_id = ?
                """, prior, current);
    }

    @Test
    void shouldShowTheCapturedElementOfEachServedTeamCitation() {
        var third = SECOND.plus(Duration.ofDays(1));
        var v3 = teams.version(course, board, a);
        var source = new SourceKind("team.work.elements");
        var citation = new EvidenceCitation(
                source,
                "snapshots/main.json",
                "main",
                null,
                null,
                1,
                1,
                "Return the cup at any counter",
                new CitationProof(CitationVerificationStatus.VERIFIED, "a".repeat(64), "b".repeat(64)),
                new ElementAnchor(v3.toString(), "main", "10:1", "sticky", "Returns"));
        var anchored = teams.resultWithCitation(scenario, team, item, v3, third, citation);
        var review = reviewOf(anchored);
        close(review, third);
        pair(secondReview, second, "JUDGED");
        pair(review, anchored, "JUDGED");
        sameProblem(second, anchored);
        var ordinary = data.result(scenario, ResultOutcome.NOT_MET, third).getId();
        long staff = account(WorkspaceRole.ADMIN);

        // The fixture copies a recorded result. Source authorization is tested separately from its wire shape.
        doReturn(Set.of(anchored)).when(evidence).permitsAll(eq(id()), anyCollection(), any());
        doReturn(true).when(evidence).permits(eq(id()), any(), eq(SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW));

        for (long reader : List.of(a, staff)) {
            var change = compare(reader, review, secondReview)
                    .path("problems")
                    .path(0)
                    .path("problem");
            assertAnchor(change.path("anchor"), v3);
        }
        var result = body(get(staff, "/practices/reviews/results/" + anchored));
        assertAnchor(result.path("evidence").path("citations").path(0).path("anchor"), v3);
        assertAnchor(result.path("problems").path(0).path("citations").path(0).path("anchor"), v3);
        assertAnchor(
                body(get(staff, "/practices/reviews/problems?openOnly=false&resultId=" + anchored))
                        .path("content")
                        .path(0)
                        .path("anchor"),
                v3);

        var nonTeam = body(get(staff, "/practices/reviews/results/" + ordinary));
        assertThat(nonTeam.path("evidence")
                        .path("citations")
                        .path(0)
                        .path("anchor")
                        .isNull())
                .isTrue();
        assertThat(nonTeam.path("problems")
                        .path(0)
                        .path("citations")
                        .path(0)
                        .path("anchor")
                        .isNull())
                .isTrue();

        doReturn(Set.of())
                .when(evidence)
                .permitsAll(eq(id()), anyCollection(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY));
        var hidden = compare(a, review, secondReview).path("problems").path(0).path("problem");
        assertThat(hidden.path("evidenceHidden").asBoolean()).isTrue();
        assertThat(hidden.path("anchor").isNull()).isTrue();
    }

    private static void assertAnchor(JsonNode anchor, UUID version) {
        assertThat(anchor.size()).isEqualTo(5);
        assertThat(anchor.path("versionId").asString()).isEqualTo(version.toString());
        assertThat(anchor.path("snapshotKey").asString()).isEqualTo("main");
        assertThat(anchor.path("elementId").asString()).isEqualTo("10:1");
        assertThat(anchor.path("kind").asString()).isEqualTo("sticky");
        assertThat(anchor.path("label").asString()).isEqualTo("Returns");
    }

    @Test
    void shouldCheckDeliveryForATeamMember() {
        assertPurpose(a, TeamReader.MEMBER, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
    }

    @Test
    void shouldCheckOperatorReviewForStaffOutsideTheTeam() {
        assertPurpose(account(WorkspaceRole.ADMIN), TeamReader.STAFF, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW);
    }

    @Test
    void shouldCheckDeliveryForStaffWhoAreAlsoMembers() {
        long staff = account(WorkspaceRole.OWNER);
        join(staff, JOINED);

        assertPurpose(staff, TeamReader.MEMBER, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
    }

    @Test
    void shouldSkipSourceChecksForAFormerMember() {
        jdbc.update(
                "DELETE FROM project_team_member WHERE workspace_id = ? AND team_id = ? AND account_id = ?",
                id(),
                team,
                a);

        assertNoReader(a);
    }

    @Test
    void shouldSkipSourceChecksForStaffOnARemovedTeam() {
        long staff = account(WorkspaceRole.ADMIN);
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE workspace_id = ? AND id = ?", id(), team);

        assertNoReader(staff);
    }

    @Test
    void shouldSkipSourceChecksForAStrangerToTheTeam() {
        assertNoReader(c);
        var stranger = accounts.save(AccountFixtures.withStatus("Stranger", Account.Status.ACTIVE));
        assertNoReader(Objects.requireNonNull(stranger.getId()));
    }

    private void assertPurpose(long reader, TeamReader teamReader, SourceUsePurpose purpose) {
        pair(secondReview, second, "JUDGED");
        assertThat(audience.teamReader(id(), team, reader)).contains(teamReader);
        assertThat(ids(results(reader, secondReview).expectStatus().isOk())).containsExactly(second.toString());
        assertThat(compare(reader, secondReview, firstReview).path("comparison").asString())
                .isEqualTo("COMPARABLE");
        verify(evidence, times(2)).permitsAll(eq(id()), anyCollection(), eq(purpose));
    }

    private void assertNoReader(long reader) {
        assertThat(audience.teamReader(id(), team, reader)).isEmpty();
        var unknown = UUID.randomUUID();
        assertThat(notFound(results(reader, secondReview))).isEqualTo(notFound(results(reader, unknown)));
        assertThat(notFound(compareRequest(reader, secondReview, firstReview)))
                .isEqualTo(notFound(compareRequest(reader, unknown, firstReview)));
        verify(evidence, never()).permitsAll(eq(id()), anyCollection(), any());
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

    @ParameterizedTest(name = "{0}")
    @EnumSource(ReviewRead.class)
    void shouldLeaveReviewRowsUnchangedWhenReading(ReviewRead route) {
        pair(secondReview, second, "JUDGED");
        long staff = account(WorkspaceRole.ADMIN);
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

        var comparePath = "/reviews/" + secondReview + "/compare?baseline=" + firstReview;
        var staffPath = "/practices/reviews";
        var teamPath = "/team-projects/" + team + "/reviews";
        var path = switch (route) {
            case TEAM_RESULTS -> "/reviews/" + secondReview + "/results?size=1";
            case TEAM_COMPARE -> comparePath;
            case TEAM_HISTORY -> teamPath + "?size=1";
            case TEAM_DETAIL -> "/reviews/" + secondReview;
            case TEAM_COVERAGE -> teamPath + "/" + secondReview + "/coverage";
            case STAFF_RESULTS -> staffPath + "/results?reviewId=" + secondReview;
            case STAFF_RESULT -> staffPath + "/results/" + second;
            case STAFF_PROBLEMS -> staffPath + "/problems?openOnly=false&resultId=" + second;
            case STAFF_PROBLEM -> staffPath + "/problems/" + teams.problemOf(second);
            case STAFF_MARKS -> staffPath + "/results/" + second + "/marks";
            case STAFF_LINEAGE -> staffPath + "/lineage?kind=RESULT&resultId=" + second;
        };
        var before = reviewReadState();
        var memberStatus = path.startsWith(staffPath) ? HttpStatus.FORBIDDEN : HttpStatus.OK;
        get(a, path).expectStatus().isEqualTo(memberStatus).expectBody(Void.class);
        assertThat(reviewReadState()).as("after a team member reads %s", route).isEqualTo(before);

        get(staff, path).expectStatus().isOk().expectBody(Void.class);
        assertThat(reviewReadState()).as("after staff read %s", route).isEqualTo(before);
    }

    /** A dedicated workspace owns these rows. Copy their contents to detect inserts, deletes and updates alike. */
    private List<String> reviewReadState() {
        var state = new ArrayList<String>();
        for (var table : REVIEW_READ_STATE) {
            state.addAll(jdbc.queryForList(
                    "SELECT '" + table + " ' || to_jsonb(t)::text FROM " + table
                            + " t WHERE workspace_id = ? ORDER BY 1",
                    String.class,
                    id()));
        }
        return state;
    }

    @Test
    void shouldListTheObservationsOfAReviewToACurrentMemberOnly() {
        pair(secondReview, second, "JUDGED");

        assertThat(ids(results(a, secondReview).expectStatus().isOk())).containsExactly(second.toString());
        assertThat(notFound(results(c, secondReview)))
                .as("C is no member of the team")
                .isEqualTo(notFound(results(c, UUID.randomUUID())));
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

    /** Course staff outside the team read the observations and the comparison as a member does. */
    @Test
    void shouldShowTheObservationsAndTheComparisonToStaffOutsideTheTeam() {
        pair(secondReview, second, "JUDGED");

        for (var role : List.of(WorkspaceRole.OWNER, WorkspaceRole.ADMIN)) {
            long staff = account(role);
            assertThat(ids(results(staff, secondReview).expectStatus().isOk()))
                    .as(role.name())
                    .containsExactly(second.toString());
            assertThat(compare(staff, secondReview, firstReview)
                            .path("comparison")
                            .asString())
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
        var comparison = compare(a, secondReview, firstReview);

        assertThat(comparison.path("comparison").asString()).isEqualTo("COMPARABLE");
        assertThat(comparison.path("problems").size()).isEqualTo(1);
        var change = comparison.path("problems").get(0);
        assertThat(change.path("state").asString()).isEqualTo("UNCHANGED");
        assertThat(change.path("problem").path("resultId").asString()).isEqualTo(second.toString());
        assertThat(change.path("priorProblemId").isString()).isTrue();
    }

    @Test
    void shouldReadNotComparableWhenTheBaselineIsNotTheReviewsOwnAndAnswerAnOutsiderAsUnknown() {
        pair(secondReview, second, "JUDGED");
        assertNotComparable(compare(a, secondReview, UUID.randomUUID()));
        assertNotComparable(compare(a, secondReview, secondReview));
        assertThat(notFound(compareRequest(c, secondReview, firstReview)))
                .as("C is no member of the team")
                .isEqualTo(notFound(compareRequest(c, UUID.randomUUID(), firstReview)));
    }

    @Test
    void shouldReadNotComparableWhileTheReviewIsOpen() {
        // A later request of version 2 that is still queued: a terminal review keeps its status.
        UUID open = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v) || jsonb_build_object(
                  'id', CAST(? AS text), 'status', 'QUEUED', 'completed_at', NULL, 'stop_reason', NULL,
                  'sealed_at', NULL, 'ordered_at', CAST(? AS text)))).*
                FROM review v WHERE v.id = ?
                """, open.toString(), SECOND.plus(Duration.ofDays(1)).toString(), secondReview);

        assertNotComparable(compare(a, open, secondReview));
    }

    @Test
    void shouldReadNotComparableOnceTheReviewedVersionEnded() {
        pair(secondReview, second, "JUDGED");
        jdbc.update("UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = ?", v2);

        assertNotComparable(compare(a, secondReview, firstReview));
    }

    /** A member of both workspaces asks in the other one, with this workspace's ids. */
    @Test
    void shouldAnswerAReviewOfAnotherWorkspaceAsUnknown() {
        pair(secondReview, second, "JUDGED");
        var other = data.scenario().workspace();
        memberships.createMembership(other, a, WorkspaceRole.MEMBER);

        assertThat(notFound(results(other, a, secondReview))).isEqualTo(notFound(results(other, a, UUID.randomUUID())));
        assertThat(notFound(compareRequest(other, a, secondReview, firstReview)))
                .isEqualTo(notFound(compareRequest(other, a, UUID.randomUUID(), firstReview)));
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
        assertThat(compare(a, secondReview, firstReview).path("comparison").asString())
                .isEqualTo("COMPARABLE");
        jdbc.update("UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = ?", v1);
        assertNotComparable(compare(a, secondReview, firstReview));

        sweeper.sweepNow();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM result WHERE id = ?", Long.class, first))
                .as("the job deleted version 1's observation")
                .isZero();
        assertNotComparable(compare(a, secondReview, firstReview));
        assertThat(ids(results(a, secondReview).expectStatus().isOk()))
                .as("version 2's observations are unchanged")
                .containsExactly(second.toString());
    }

    private static void assertNotComparable(JsonNode comparison) {
        assertThat(comparison.path("comparison").asString()).isEqualTo("NOT_COMPARABLE");
        assertThat(comparison.path("problems").size()).isZero();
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

    private WebTestClient.ResponseSpec get(long reader, String path) {
        return client.get()
                .uri("/workspaces/" + course.getWorkspaceSlug() + path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + reader))
                .exchange();
    }

    private WebTestClient.ResponseSpec compareRequest(long reader, UUID review, UUID baseline) {
        return compareRequest(course, reader, review, baseline);
    }

    private WebTestClient.ResponseSpec compareRequest(Workspace workspace, long reader, UUID review, UUID baseline) {
        return client.get()
                .uri(
                        "/workspaces/{slug}/reviews/{review}/compare?baseline={baseline}",
                        workspace.getWorkspaceSlug(),
                        review,
                        baseline)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + reader))
                .exchange();
    }

    private JsonNode compare(long reader, UUID review, UUID baseline) {
        return body(compareRequest(reader, review, baseline));
    }

    private static JsonNode body(WebTestClient.ResponseSpec response) {
        return Objects.requireNonNull(response.expectStatus()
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
