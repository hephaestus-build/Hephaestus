package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.profile.ProfileOverviewRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import jakarta.persistence.EntityManagerFactory;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.SessionFactory;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The admin result readers serve a team review's results to the readers that the content audience guard lets read the
 * team, and to no one else: once the team is removed, lists and counts leave them out, and a read by id answers as for
 * an unknown id. The tests use a workspace owner before and after joining the team. The person routes leave team
 * results out. An operational result is the positive control for the staff routes.
 */
class TeamReviewResultReadersIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ResultRepository results;

    @Autowired
    private ProblemRepository problems;

    @Autowired
    private ProfileOverviewRepository profile;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private WebTestClient http;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private PlatformTransactionManager transactions;

    private Scenario scm;
    private Scenario teamWork;
    private TeamReviewRows rows;
    private UUID team;
    private long ws;
    private long developer;
    private Result shown;
    private Result ofTeam;
    private Problem teamProblem;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scm = data.scenario();
        ws = scm.workspace().getId();
        developer = Objects.requireNonNull(scm.account().getId());
        rows = new TeamReviewRows(jdbc);
        rows.teamMentoring(ws, true);
        team = rows.team(ws, Objects.requireNonNull(data.member(ws).getId()));
        var at = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(3600);
        shown = data.operationalResult(scm, ResultOutcome.NOT_MET, at);
        teamWork = data.onOtherWork(scm);
        ofTeam = data.result(teamWork, ResultOutcome.NOT_MET, at.minusSeconds(60), at.plusSeconds(60));
        rows.readBy(ofTeam.getReviewId(), team);
        teamProblem = problems.findByWorkspaceIdAndResultIdOrderByPositionAsc(ws, ofTeam.getId())
                .getFirst();
    }

    @Test
    void shouldKeepPersonalFindingsOnThePersonsOwnRoutesEvenWhenTheReaderIsStaff() {
        var personal = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, Instant.now());
        var problem = problems.findByWorkspaceIdAndResultIdOrderByPositionAsc(ws, personal.getId())
                .getFirst();
        var mark = data.mark(personal, ResultMarkKind.INCORRECT, developer);
        var feedback = rows.feedback(personal.getReviewId(), personal, "PRACTICE_PAGE", "READY", null, false);
        var root = "/practices/reviews/";
        var scope = "reviewId=" + personal.getReviewId();
        assertThat(body("/practices/results?size=100"))
                .contains(personal.getId().toString());
        assertThat(body("/practices/results/" + personal.getId()))
                .contains(problem.getId().toString());
        var elevated = "mock-jwt-admin-"
                + accounts.save(new Account("Elevated instance admin")).getId();
        var member = "mock-jwt-member-" + data.member(ws).getId();
        for (var reader : List.of(elevated, member)) {
            get(root + "results/" + personal.getId(), reader)
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
            get(root + "problems/" + problem.getId(), reader)
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
            get(root + "lineage?kind=RESULT&resultId=" + personal.getId(), reader)
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
        }
        long admin = Objects.requireNonNull(data.member(ws).getId());
        role(admin, "ADMIN");
        for (var reader : List.of(
                ReviewIntegrationData.memberToken(scm), "mock-jwt-member-" + admin, "mock-jwt-admin-" + admin)) {
            for (var list : List.of("results?", "problems?openOnly=false&")) {
                get(root + list + "size=1", reader)
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath("$.totalElements")
                        .isEqualTo(1)
                        .jsonPath("$.content[0].reviewId")
                        .isEqualTo(shown.getReviewId().toString());
                get(root + list + scope, reader)
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath("$.totalElements")
                        .isEqualTo(0);
            }
            get(root + "tab-counts?" + scope, reader)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.results")
                    .isEqualTo(0)
                    .jsonPath("$.problems")
                    .isEqualTo(0);
            for (var path : List.of(
                    "results/" + personal.getId(),
                    "results/" + personal.getId() + "/marks",
                    "problems/" + problem.getId(),
                    "lineage?kind=REVIEW&reviewId=" + personal.getReviewId(),
                    "lineage?kind=RESULT&resultId=" + personal.getId(),
                    "lineage?kind=PROBLEM&problemId=" + problem.getId())) {
                get(root + path, reader).expectStatus().isNotFound().expectBody(Void.class);
            }
            for (var entry : Map.of(
                            "ITEM&itemId=" + personal.getItemId(),
                            "item:" + personal.getItemId(),
                            "FEEDBACK&feedbackId=" + feedback,
                            "feedback:" + feedback)
                    .entrySet()) {
                get(root + "lineage?kind=" + entry.getKey(), reader)
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath("$.nodes.length()")
                        .isEqualTo(1)
                        .jsonPath("$.nodes[0].id")
                        .isEqualTo(entry.getValue())
                        .jsonPath("$.edges")
                        .isEmpty();
            }
            assertThat(body(root + "lineage?kind=REVIEW&reviewId=" + shown.getReviewId(), reader))
                    .contains("result:" + shown.getId());
            mark(HttpMethod.POST, personal.getId(), "", Map.of("kind", "ACCEPTED", "reason", "Intentional"), reader)
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }
        assertThat(marks(personal.getId())).containsExactly(mark.getId() + ":INCORRECT:true");
        // A mark set before staff lost the finding still withholds feedback, so staff can take it back.
        mark(HttpMethod.DELETE, personal.getId(), "/" + mark.getId(), Map.of("reason", "Corrected"))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.id")
                .isEqualTo(mark.getId().toString())
                .jsonPath("$.removalReason")
                .isEqualTo("Corrected");
        assertThat(marks(personal.getId())).containsExactly(mark.getId() + ":INCORRECT:false");
    }

    @Test
    void shouldLeaveTheOutcomeOfAPersonalReviewOutOfEveryStaffViewOfTheReview() {
        var personal = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, Instant.now());
        long admin = Objects.requireNonNull(data.member(ws).getId());
        role(admin, "ADMIN");
        for (var reader : List.of(ReviewIntegrationData.memberToken(scm), "mock-jwt-member-" + admin)) {
            for (var result : List.of(personal, shown)) {
                boolean counted = result.getId().equals(shown.getId());
                var review = "/practices/reviews/" + result.getReviewId();
                for (var view : Map.of(
                                "/practices/reviews?reviewId=" + result.getReviewId(), "$.content[0]", review, "$")
                        .entrySet()) {
                    var body = get(view.getKey(), reader).expectStatus().isOk().expectBody();
                    body.jsonPath(view.getValue() + ".contentState")
                            .isEqualTo("SHOWN")
                            .jsonPath(view.getValue() + ".practices[0].status")
                            .isEqualTo("DONE")
                            .jsonPath(view.getValue() + ".practices[0].itemCounts.reviewed")
                            .isEqualTo(1);
                    for (var counts : List.of(".results", ".practices[0].results")) {
                        if (counted)
                            body.jsonPath(view.getValue() + counts + ".notMet").isEqualTo(1);
                        else body.jsonPath(view.getValue() + counts).isEmpty();
                    }
                }
                var pair = get(review + "/coverage", reader)
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath("$.practices[0].item.status")
                        .isEqualTo("JUDGED");
                if (counted)
                    pair.jsonPath("$.practices[0].item.resultId")
                            .isEqualTo(result.getId().toString());
                else pair.jsonPath("$.practices[0].item.resultId").isEmpty();
                var trace = get("/practices/items/" + result.getItemId() + "/trace", reader)
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath("$.practices[0].review.id")
                        .isEqualTo(result.getReviewId().toString());
                if (counted) trace.jsonPath("$.practices[0].results.notMet").isEqualTo(1);
                else trace.jsonPath("$.practices[0].results").isEmpty();
            }
        }
    }

    /** A refusal can name the outcome that the review tried to record, so it stays out as the outcome does. */
    @Test
    void shouldTellStaffWhyAResultWasWithheldOnlyWhenTheyReadTheResultsOfTheReview() {
        var other = data.onOtherWork(scm);
        var personal = data.result(other, ResultOutcome.NOT_MET, Instant.now());
        data.withheldAtCreation(other, personal);
        data.withheldAtCreation(scm, shown);
        String refusal = CandidateRefusal.PROBLEM_UNCONFIRMED.wireValue();
        for (var result : List.of(personal, shown)) {
            for (var update : List.of(
                    "UPDATE review_item SET reason = :reason WHERE review_id = :review AND state = 'WITHHELD'",
                    "UPDATE review_practice SET status = 'WITHHELD', reason = :reason"
                            + " WHERE review_id = :review AND status = 'QUEUED'"))
                assertThat(jdbc.sql(update)
                                .param("reason", refusal)
                                .param("review", result.getReviewId())
                                .update())
                        .isEqualTo(1);
        }

        for (var result : List.of(personal, shown)) {
            var expected = result.getId().equals(shown.getId()) ? refusal : ReviewStopReason.RESULT_WITHHELD.name();
            var review = "/practices/reviews/" + result.getReviewId();
            get(review)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.practices[?(@.status == 'WITHHELD')].reason")
                    .isEqualTo(expected);
            get("/practices/reviews?reviewId=" + result.getReviewId())
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.content[0].practices[?(@.status == 'WITHHELD')].reason")
                    .isEqualTo(expected);
            get(review + "/coverage")
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.practices[?(@.item.status == 'WITHHELD')].item.reason")
                    .isEqualTo(expected);
            get("/practices/items/" + result.getItemId() + "/trace")
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.practices[*].withheldReasons[*].reason")
                    .isEqualTo(expected);
        }
    }

    @Test
    void shouldLeaveOutWhyAPersonalReviewOrItsScriptStoppedWhenThatIsAboutTheResult() {
        String error = "met_coverage_incomplete: a MET result needs complete coverage";
        var personal = data.result(
                data.onOtherWork(scm),
                ResultOutcome.NOT_MET,
                Instant.now(),
                ReviewStatus.PARTIAL,
                ReviewStopReason.EVIDENCE_TOO_LARGE);
        for (var result : List.of(personal, shown)) scriptFailed(result, "INVALID_CANDIDATE", error);

        assertThat(body("/practices/reviews?reviewId=" + shown.getReviewId())).contains("INVALID_CANDIDATE", error);
        assertThat(body("/practices/reviews/" + shown.getReviewId())).contains("INVALID_CANDIDATE", error);
        assertThat(body("/practices/reviews?reviewId=" + personal.getReviewId()))
                .contains(personal.getReviewId().toString(), "\"scriptKind\":\"CUSTOM\"")
                .doesNotContain("EVIDENCE_TOO_LARGE", "INVALID_CANDIDATE", "met_coverage_incomplete");
        assertThat(body("/practices/reviews/" + personal.getReviewId()))
                .contains("\"scriptKind\":\"CUSTOM\"")
                .doesNotContain("EVIDENCE_TOO_LARGE", "INVALID_CANDIDATE", "met_coverage_incomplete");
    }

    /**
     * The runner also stops an attempt to record Met as too large. The same review must read alike, byte for byte, when
     * the runner stopped it for another reason about its candidate.
     */
    @Test
    void shouldReadAPersonalReviewThatWasTooLargeAsOneWhoseCandidateWasRefused() {
        var other = data.onOtherWork(scm);
        var personal = data.result(
                other, ResultOutcome.NOT_MET, Instant.now(), ReviewStatus.PARTIAL, ReviewStopReason.EVIDENCE_TOO_LARGE);
        data.withheldAtCreation(other, personal);
        scriptFailed(personal, "TOO_LARGE", "met_coverage_incomplete");
        var review = "/practices/reviews/" + personal.getReviewId();
        var routes = List.of(
                review,
                "/practices/reviews?reviewId=" + personal.getReviewId(),
                review + "/coverage",
                "/practices/items/" + personal.getItemId() + "/trace");

        ended(personal, ReviewStopReason.EVIDENCE_TOO_LARGE, ReviewStopReason.EVIDENCE_TOO_LARGE, "TOO_LARGE");
        var tooLarge = routes.stream().map(this::body).toList();
        ended(personal, ReviewStopReason.EXECUTION_INCOMPLETE, ReviewStopReason.EXECUTION_FAILED, "OFF_FORMAT");
        var refused = routes.stream().map(this::body).toList();

        assertThat(tooLarge).isEqualTo(refused);
        assertThat(tooLarge.getFirst()).contains("EXECUTION_INCOMPLETE", "EXECUTION_FAILED");
        assertThat(tooLarge.get(2)).contains("EXECUTION_FAILED");
        assertThat(tooLarge.get(3)).contains("EXECUTION_FAILED");
    }

    @Test
    void shouldShowTheScriptErrorOfATrialOnlyWhenItReadTheRequestersOwnWork() {
        String error = "Error: the work says so";
        var trial = data.operationalResult(data.onOtherWork(scm), ResultOutcome.NOT_MET, Instant.now());
        scriptFailed(trial, "ERROR", error);
        // A trial has no result; only this fixture turns a review with one into a trial.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.sql("SET LOCAL session_replication_role = replica").update();
            jdbc.sql("UPDATE review SET origin='TRIAL',requested_by_id=:requester WHERE id=:id AND workspace_id=:ws")
                    .param("requester", developer)
                    .param("id", trial.getReviewId())
                    .param("ws", ws)
                    .update();
        });
        var routes = List.of(
                "/practices/reviews?reviewId=" + trial.getReviewId(), "/practices/reviews/" + trial.getReviewId());

        for (var route : routes) assertThat(body(route)).contains(error, "\"errorWithheld\":false");

        long other = Objects.requireNonNull(data.member(ws).getId());
        for (var detail : List.of("{\"developerId\":" + other + "}", "{\"developerId\":null}", "{}")) {
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.sql("SET LOCAL session_replication_role = replica").update();
                assertThat(jdbc.sql(
                                        "UPDATE review_item SET detail=CAST(:detail AS jsonb) WHERE review_id=:id AND workspace_id=:ws")
                                .param("detail", detail)
                                .param("id", trial.getReviewId())
                                .param("ws", ws)
                                .update())
                        .isEqualTo(1);
            });
            for (var route : routes)
                assertThat(body(route))
                        .as(detail)
                        .contains("\"stopReason\":\"ERROR\"", "\"errorWithheld\":true")
                        .doesNotContain(error);
        }
    }

    @Test
    void shouldListAndCountATeamReviewsResultsAndProblemsOnlyForTeamMembers() {
        assertThat(body("/practices/reviews/results?size=100"))
                .contains(shown.getId().toString())
                .doesNotContain(ofTeam.getId().toString());
        assertThat(body("/practices/reviews/problems?openOnly=false&size=100"))
                .doesNotContain(teamProblem.getId().toString());
        for (var list : List.of("/practices/reviews/results?", "/practices/reviews/problems?openOnly=false&"))
            total(list + "reviewId=" + ofTeam.getReviewId(), 0);

        rows.join(ws, team, developer);
        assertThat(body("/practices/reviews/results?size=100"))
                .contains(shown.getId().toString(), ofTeam.getId().toString());
        assertThat(body("/practices/reviews/problems?openOnly=false&size=100"))
                .contains(teamProblem.getId().toString());
        for (var list : List.of("/practices/reviews/results?", "/practices/reviews/problems?openOnly=false&"))
            total(list + "reviewId=" + ofTeam.getReviewId(), 1);
    }

    /**
     * The guard answers once per read with every team the reader may read, so a read costs as many statements in a
     * workspace with one team as in one with many: no question per team or per row.
     */
    @Test
    void shouldReadTheReadableTeamsOncePerRequestWhateverTheNumberOfTeams() {
        rows.join(ws, team, developer);
        var statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        try {
            var counts = new ArrayList<Long>();
            for (int more : List.of(0, 5)) {
                for (int i = 0; i < more; i++)
                    rows.team(ws, Objects.requireNonNull(data.member(ws).getId()));
                long before = statistics.getPrepareStatementCount();
                total("/practices/reviews/results?reviewId=" + ofTeam.getReviewId() + "&", 1);
                counts.add(statistics.getPrepareStatementCount() - before);
            }
            assertThat(counts.getFirst()).as("statements of one read").isPositive();
            assertThat(counts.getLast()).isEqualTo(counts.getFirst());
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
    }

    @Test
    void shouldListAndCountNoResultOrProblemOfARemovedTeamsReview() {
        removeTeam();
        assertThat(body("/practices/reviews/results?size=100"))
                .contains(shown.getId().toString())
                .doesNotContain(ofTeam.getId().toString());
        assertThat(body("/practices/reviews/problems?openOnly=false&size=100"))
                .contains(shown.getId().toString())
                .doesNotContain(ofTeam.getId().toString(), teamProblem.getId().toString());
        for (var list : List.of("/practices/reviews/results?", "/practices/reviews/problems?openOnly=false&")) {
            total(list + "reviewId=" + ofTeam.getReviewId(), 0);
            total(list + "reviewId=" + shown.getReviewId(), 1);
        }
    }

    @Test
    void shouldShowATeamReviewsResultProblemAndMarksByIdOnlyToTeamMembers() {
        var mark = data.mark(ofTeam, ResultMarkKind.INCORRECT, developer);
        readsAsUnknown("/practices/reviews/results/%s", ofTeam.getId());
        readsAsUnknown("/practices/reviews/results/%s/marks", ofTeam.getId());
        readsAsUnknown("/practices/reviews/problems/%s", teamProblem.getId());

        rows.join(ws, team, developer);
        for (var path : List.of(
                "/practices/reviews/results/" + ofTeam.getId(), "/practices/reviews/problems/" + teamProblem.getId()))
            get(path).expectStatus().isOk().expectBody(Void.class);
        assertThat(body("/practices/reviews/results/" + ofTeam.getId() + "/marks"))
                .contains(mark.getId().toString());
        readsAsUnknown("/practices/results/%s", ofTeam.getId());
        jdbc.sql("DELETE FROM project_team_member WHERE workspace_id=? AND team_id=? AND account_id=?")
                .params(ws, team, developer)
                .update();
        readsAsUnknown("/practices/reviews/results/%s", ofTeam.getId());
        readsAsUnknown("/practices/reviews/results/%s/marks", ofTeam.getId());
        readsAsUnknown("/practices/reviews/problems/%s", teamProblem.getId());
        total("/practices/reviews/results?reviewId=" + ofTeam.getReviewId(), 0);
    }

    @Test
    void shouldAnswerAResultOrProblemOfARemovedTeamsReviewByIdAsUnknown() {
        removeTeam();
        readsAsUnknown("/practices/reviews/results/%s", ofTeam.getId());
        readsAsUnknown("/practices/reviews/results/%s/marks", ofTeam.getId());
        readsAsUnknown("/practices/reviews/problems/%s", teamProblem.getId());
        readsAsUnknown("/practices/results/%s", ofTeam.getId());
        get("/practices/reviews/results/" + shown.getId()).expectStatus().isOk().expectBody(Void.class);
        get("/practices/results/" + shown.getId()).expectStatus().isOk().expectBody(Void.class);
    }

    @Test
    void shouldChangeNoMarkOfATeamResult() {
        rows.join(ws, team, developer);
        var mark = data.mark(ofTeam, ResultMarkKind.INCORRECT, developer);

        mark(HttpMethod.POST, ofTeam.getId(), "", Map.of("kind", "ACCEPTED", "reason", "Intentional tradeoff"))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        mark(HttpMethod.DELETE, ofTeam.getId(), "/" + mark.getId(), Map.of("reason", "Corrected"))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        mark(HttpMethod.POST, shown.getId(), "", Map.of("kind", "ACCEPTED", "reason", "Intentional tradeoff"))
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);

        assertThat(jdbc.sql("SELECT kind || ':' || (removed_at IS NULL) FROM result_mark WHERE result_id = :id")
                        .param("id", ofTeam.getId())
                        .query(String.class)
                        .list())
                .containsExactly("INCORRECT:true");
    }

    @Test
    void shouldShowATeamReviewInALineageOnlyToTeamMembers() {
        var lineage = "/practices/reviews/lineage?kind=";
        for (var root : List.of(
                "REVIEW&reviewId=" + ofTeam.getReviewId(),
                "RESULT&resultId=" + ofTeam.getId(),
                "PROBLEM&problemId=" + teamProblem.getId()))
            get(lineage + root).expectStatus().isNotFound().expectBody(Void.class);
        assertThat(body(lineage + "ITEM&itemId=" + teamWork.item().getId()))
                .doesNotContain(ofTeam.getReviewId().toString());

        rows.join(ws, team, developer);
        for (var root : List.of(
                "REVIEW&reviewId=" + ofTeam.getReviewId(),
                "RESULT&resultId=" + ofTeam.getId(),
                "PROBLEM&problemId=" + teamProblem.getId()))
            assertThat(body(lineage + root)).contains(ofTeam.getReviewId().toString());
        assertThat(body(lineage + "ITEM&itemId=" + teamWork.item().getId()))
                .contains(ofTeam.getReviewId().toString());
    }

    @Test
    void shouldShowNoReviewOfARemovedTeamInALineage() {
        removeTeam();
        var lineage = "/practices/reviews/lineage?kind=";
        get(lineage + "REVIEW&reviewId=" + ofTeam.getReviewId())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        get(lineage + "RESULT&resultId=" + ofTeam.getId())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        get(lineage + "PROBLEM&problemId=" + teamProblem.getId())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(body(lineage + "ITEM&itemId=" + teamWork.item().getId()))
                .doesNotContain(ofTeam.getReviewId().toString(), ofTeam.getId().toString());
        assertThat(body(lineage + "RESULT&resultId=" + shown.getId()))
                .contains(shown.getReviewId().toString());
    }

    @Test
    void shouldShowTheDeveloperNoResultOrReviewOfATeamReview() {
        assertThat(body("/practices/results?size=100"))
                .contains(shown.getId().toString())
                .doesNotContain(ofTeam.getId().toString());
        assertThat(body("/practice-profile/reviews?size=100"))
                .contains(shown.getReviewId().toString())
                .doesNotContain(ofTeam.getReviewId().toString());
        readsAsUnknown("/practice-profile/reviews/%s", ofTeam.getReviewId());
        readsAsUnknown("/practices/items/" + teamWork.item().getId() + "/own-trace?reviewId=%s", ofTeam.getReviewId());
    }

    @Test
    void shouldReadNoTeamResultIntoStandingsTheProfileOrTheWorkspaceCohort() {
        assertThat(results.forDevelopersSince(ws, List.of(developer), Instant.EPOCH, false, false))
                .extracting(row -> row.id())
                .contains(shown.getId())
                .doesNotContain(ofTeam.getId());
        assertThat(results.placesOnWork(ws, developer, List.of(shown.getReviewId(), ofTeam.getReviewId())))
                .containsOnlyKeys(shown.getReviewId());
        assertThat(results.findLatestShownOfDeveloper(ws, developer))
                .as("a team result is newer")
                .map(Result::getId)
                .contains(shown.getId());
        var older = data.result(
                data.onOtherWork(scm),
                ResultOutcome.NOT_MET,
                shown.getRecordedAt().minusSeconds(600));
        rows.readBy(older.getReviewId(), team);
        assertThat(profile.firstOpportunities(ws, developer))
                .as("a team result is older")
                .singleElement()
                .satisfies(first -> {
                    assertThat(first.getPracticeId()).isEqualTo(shown.getPracticeId());
                    assertThat(first.getRecordedAt()).isEqualTo(shown.getRecordedAt());
                });

        var onlyInTeams = data.member(ws);
        long other = Objects.requireNonNull(onlyInTeams.getId());
        var theirs = data.result(
                new Scenario(scm.workspace(), onlyInTeams, scm.practice(), teamWork.item()),
                ResultOutcome.NOT_MET,
                Instant.now().minusSeconds(60));
        rows.readBy(theirs.getReviewId(), team);
        assertThat(results.developersSince(ws, Instant.EPOCH))
                .contains(developer)
                .doesNotContain(other);
    }

    @Test
    void shouldShowNoTeamReviewAsTheActiveReview() {
        Review active = data.activeReview(scm, developer, ReviewStatus.QUEUED, Instant.now(), developer);
        assertThat(profile.withoutObservations(ws, developer, Instant.EPOCH))
                .map(ProfileOverviewRepository.ReviewAttempt::getReviewId)
                .contains(active.getId());

        rows.readBy(active.getId(), team);

        assertThat(profile.withoutObservations(ws, developer, Instant.EPOCH)).isEmpty();
    }

    /**
     * Elevation lets an instance admin configure the workspace and read run status. Reading operational findings
     * requires an explicit admin or owner role in the workspace (ADR 0164, amendment of 6 December).
     */
    @Test
    void shouldServeOperationalResultsAndProblemsOnlyToAnExplicitWorkspaceAdmin() {
        var problem = problems.findByWorkspaceIdAndResultIdOrderByPositionAsc(ws, shown.getId())
                .getFirst();
        var content = List.of(
                "/practices/reviews/results?size=100",
                "/practices/reviews/problems?openOnly=false&size=100",
                "/practices/reviews/results/" + shown.getId(),
                "/practices/reviews/results/" + shown.getId() + "/marks",
                "/practices/reviews/problems/" + problem.getId(),
                "/practices/reviews/lineage?kind=RESULT&resultId=" + shown.getId(),
                "/practices/items/" + scm.item().getId() + "/trace");
        var elevated = "mock-jwt-admin-"
                + accounts.save(new Account("Elevated instance admin")).getId();
        var memberOnly = "mock-jwt-admin-" + data.member(ws).getId();

        assertSoftly(softly -> {
            for (var token : List.of(elevated, memberOnly))
                for (var path : content) {
                    var read = get(path, token).expectBody(String.class).returnResult();
                    // A refusal's problem instance echoes the requested path, ids included.
                    softly.assertThat(Objects.requireNonNullElse(read.getResponseBody(), "")
                                    .replaceAll("\"instance\":\"[^\"]*\"", ""))
                            .as(path)
                            .doesNotContain(
                                    shown.getId().toString(), problem.getId().toString());
                    softly.assertThat(read.getStatus().value()).as(path).isEqualTo(403);
                }
        });
        for (var token : List.of(elevated, memberOnly))
            for (var path : List.of("/practices/reviews/queue", "/practices/review-settings"))
                get(path, token).expectStatus().isOk().expectBody(Void.class);

        var mark = data.mark(shown, ResultMarkKind.INCORRECT, developer);
        var marksBefore = marks(shown.getId());
        for (var token : List.of(elevated, memberOnly)) {
            mark(HttpMethod.POST, shown.getId(), "", Map.of("kind", "ACCEPTED", "reason", "Intentional"), token)
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
            mark(HttpMethod.DELETE, shown.getId(), "/" + mark.getId(), Map.of("reason", "Corrected"), token)
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
        }
        assertThat(marks(shown.getId())).as("marks after the refused writes").isEqualTo(marksBefore);

        assertThat(body("/practices/reviews/results?size=100"))
                .as("the owner")
                .contains(shown.getId().toString());

        long admin = Objects.requireNonNull(data.member(ws).getId());
        role(admin, "ADMIN");
        var explicit = "mock-jwt-member-" + admin;
        var instanceAdmin = "mock-jwt-admin-" + admin;
        assertThat(body("/practices/reviews/results?size=100", explicit))
                .contains(shown.getId().toString())
                .doesNotContain(ofTeam.getId().toString());
        assertThat(body("/practices/reviews/results?size=100", instanceAdmin))
                .as("an instance admin who holds the admin role")
                .contains(shown.getId().toString());
        rows.join(ws, team, admin);
        assertThat(body("/practices/reviews/results?size=100", explicit))
                .contains(shown.getId().toString(), ofTeam.getId().toString());

        role(admin, "MEMBER");
        for (var token : List.of(explicit, instanceAdmin))
            get("/practices/reviews/results?size=100", token)
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
    }

    private void role(long account, String role) {
        jdbc.sql("UPDATE membership SET role = :role WHERE workspace_id = :ws AND account_id = :account")
                .param("role", role)
                .param("ws", ws)
                .param("account", account)
                .update();
    }

    private List<@Nullable String> marks(UUID result) {
        return jdbc.sql("SELECT id || ':' || kind || ':' || (removed_at IS NULL) FROM result_mark"
                        + " WHERE result_id = :id ORDER BY id")
                .param("id", result)
                .query(String.class)
                .list();
    }

    /** A team row's id reads as an unknown id does: the same status and the same body, but for the id and request. */
    private void readsAsUnknown(String path, UUID teamId) {
        UUID unknown = UUID.randomUUID();
        String ofTeam = notFound(path.formatted(teamId)).replace(teamId.toString(), "ID");
        String ofNothing = notFound(path.formatted(unknown)).replace(unknown.toString(), "ID");
        assertThat(ofTeam).as(path).isEqualTo(ofNothing);
    }

    private String notFound(String path) {
        return Objects.requireNonNull(get(path)
                        .expectStatus()
                        .isNotFound()
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody())
                .replaceAll("\"requestId\":\"[^\"]*\"", "");
    }

    /** Rewrites how the review, its withheld practice and its script ended. */
    private void ended(Result result, ReviewStopReason review, ReviewStopReason practice, String script) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            // A closed review keeps its stop reason; only this fixture gives one review two ends.
            jdbc.sql("SET LOCAL session_replication_role = replica").update();
            for (var update : Map.of(
                            "UPDATE review SET stop_reason=:reason WHERE id=:review",
                            review.name(),
                            "UPDATE review_item SET reason=:reason WHERE review_id=:review AND state='WITHHELD'",
                            practice.name(),
                            "UPDATE review_practice SET status='WITHHELD',reason=:reason WHERE review_id=:review"
                                    + " AND status IN ('QUEUED','WITHHELD')",
                            practice.name(),
                            "UPDATE review_job_script_run SET stop_reason=:reason WHERE job_id IN"
                                    + " (SELECT id FROM review_job WHERE review_id=:review)",
                            script)
                    .entrySet())
                assertThat(jdbc.sql(update.getKey())
                                .param("reason", update.getValue())
                                .param("review", result.getReviewId())
                                .update())
                        .as(update.getKey())
                        .isEqualTo(1);
        });
    }

    private void scriptFailed(Result result, String stop, String error) {
        assertThat(jdbc.sql("""
                INSERT INTO review_job_script_run(job_id,attempt,practice_id,workspace_id,practice_version_id,status,
                    script_kind,stop_reason,error,finished_at)
                VALUES(:job,1,:practice,:ws,:version,'FAILED','CUSTOM',:stop,:error,now())
                """)
                        .param("job", data.job(result))
                        .param("practice", result.getPracticeId())
                        .param("ws", ws)
                        .param("version", result.getPracticeVersionId())
                        .param("stop", stop)
                        .param("error", error)
                        .update())
                .isEqualTo(1);
    }

    private String body(String path, String token) {
        return Objects.requireNonNull(get(path, token)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

    private String body(String path) {
        return Objects.requireNonNull(get(path)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

    private void total(String path, int total) {
        get(path).expectStatus().isOk().expectBody().jsonPath("$.totalElements").isEqualTo(total);
    }

    private WebTestClient.ResponseSpec mark(HttpMethod method, UUID result, String suffix, Map<String, String> body) {
        return mark(method, result, suffix, body, ReviewIntegrationData.memberToken(scm));
    }

    private WebTestClient.ResponseSpec mark(
            HttpMethod method, UUID result, String suffix, Map<String, String> body, String token) {
        return http.method(method)
                .uri(root() + "/practices/reviews/results/" + result + "/marks" + suffix)
                .headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    private WebTestClient.ResponseSpec get(String path) {
        return get(path, ReviewIntegrationData.memberToken(scm));
    }

    private WebTestClient.ResponseSpec get(String path, String token) {
        return http.get()
                .uri(root() + path)
                .headers(h -> h.setBearerAuth(token))
                .exchange();
    }

    private String root() {
        return "/workspaces/" + scm.workspace().getWorkspaceSlug();
    }

    private void removeTeam() {
        jdbc.sql("UPDATE project_team SET removed_at = now() WHERE id = :team")
                .param("team", team)
                .update();
    }
}
