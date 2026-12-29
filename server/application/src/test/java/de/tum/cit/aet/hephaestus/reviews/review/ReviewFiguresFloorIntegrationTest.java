package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;

/**
 * The admin figures count whole UTC days. Each readable piece counts, even on a quiet day.
 */
class ReviewFiguresFloorIntegrationTest extends BaseIntegrationTest {
    private static final Instant DAY = Instant.parse("2026-03-10T00:00:00Z");
    private static final String ONE_DAY = "?from=2026-03-10T00:00:00Z&to=2026-03-11T00:00:00Z";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private WebTestClient http;

    private Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
    }

    @Test
    void shouldShowOneReadableReviewAndResultAndFeedback() {
        reviewWithFeedback(scenario, ResultOutcome.MET, DAY.plusSeconds(3600));

        var overview = body("/overview" + ONE_DAY);

        assertThat(overview.at("/reviews/complete").asInt()).isOne();
        assertThat(overview.at("/reviews/failed").asInt()).isZero();
        assertThat(overview.at("/workKinds/scm.pull_request").asInt()).isOne();
        assertThat(overview.at("/buckets/0/reviews").asInt()).isOne();
        assertThat(overview.at("/buckets/0/results").asInt()).isOne();
        assertThat(overview.at("/practices/0/results/met").asInt()).isOne();
        assertThat(overview.at("/results/met").asInt()).isOne();
        assertThat(overview.at("/resultsMarkedIncorrect").asInt()).isZero();
        assertThat(overview.at("/feedback/delivered").asInt()).isOne();
        assertThat(overview.at("/buckets/0/feedback").asInt()).isOne();
        assertThat(overview.at("/practices/0/feedback/delivered").asInt()).isOne();
    }

    @Test
    void shouldShowZeroFeedbackForOneReviewWithoutFeedback() {
        timed(scenario, DAY.plusSeconds(3600));

        var overview = body("/overview" + ONE_DAY);

        assertThat(overview.at("/buckets/0/reviews").asInt()).isOne();
        assertThat(overview.at("/buckets/0/feedback").asInt()).isZero();
        assertThat(overview.at("/feedback/withheld").isInt()).isTrue();
        assertThat(overview.at("/feedback/withheld").asInt()).isZero();
    }

    @Test
    void shouldGiveTheOverviewFiguresForFiveReviewsWithoutCountingPrivateFeedback() {
        IntStream.range(0, 5)
                .forEach(i ->
                        reviewWithFeedback(data.onOtherWork(scenario), ResultOutcome.MET, DAY.plusSeconds(3600L + i)));
        var privateResult = review(scenario, ResultOutcome.MET, DAY.plusSeconds(3700));
        new BoardReviewRows(jdbc)
                .feedback(privateResult.getReviewId(), privateResult, "CONVERSATION", "DELIVERED", null, true);

        var overview = body("/overview" + ONE_DAY);

        assertThat(overview.at("/reviews/complete").asInt()).isEqualTo(6);
        assertThat(overview.at("/reviews/failed").isInt()).isTrue();
        assertThat(overview.at("/reviews/failed").asInt()).isZero();
        assertThat(overview.at("/results/met").asInt()).isEqualTo(6);
        assertThat(overview.at("/results/notMet").asInt()).isZero();
        assertThat(overview.at("/resultsMarkedIncorrect").asInt()).isZero();
        assertThat(overview.at("/feedback/delivered").asInt()).isEqualTo(5);
        assertThat(overview.at("/buckets/0/reviews").asInt()).isEqualTo(6);
        assertThat(overview.at("/buckets/0/results").asInt()).isEqualTo(6);
        assertThat(overview.at("/buckets/0/feedback").asInt()).isEqualTo(5);
        assertThat(overview.at("/practices/0/results/met").asInt()).isEqualTo(6);
        assertThat(overview.at("/practices/0/feedback/delivered").asInt()).isEqualTo(5);
    }

    @Test
    void omitsPersonalResultsAndCorrectionsButCountsTheirReviewsAndReadableFeedback() {
        IntStream.range(0, 5)
                .forEach(i ->
                        reviewWithFeedback(data.onOtherWork(scenario), ResultOutcome.MET, DAY.plusSeconds(3600L + i)));
        var at = DAY.plusSeconds(7200);
        IntStream.range(0, 5).forEach(i -> {
            var practice = i == 0 ? otherPractice("personal-only") : scenario;
            var personal = createdAt(data.result(data.onOtherWork(practice), ResultOutcome.NOT_MET, at), at);
            data.mark(
                    personal,
                    ResultMarkKind.INCORRECT,
                    Objects.requireNonNull(scenario.account().getId()));
            new BoardReviewRows(jdbc)
                    .feedback(personal.getReviewId(), personal, "PRACTICE_PAGE", "DELIVERED", null, true);
        });
        var after = body("/overview" + ONE_DAY);

        assertThat(after.at("/results/notMet").asInt()).isZero();
        assertThat(after.at("/resultsMarkedIncorrect").asInt()).isZero();
        assertThat(after.at("/buckets/0/results").asInt()).isEqualTo(5);
        assertThat(after.at("/buckets/0/breakdown/resultsByPractice").size()).isOne();
        assertThat(after.path("practices").size()).isOne();
        assertThat(after.at("/results/met").asInt()).isEqualTo(5);
        assertThat(after.at("/reviews/complete").asInt()).isEqualTo(10);
        assertThat(after.at("/feedback/delivered").asInt()).isEqualTo(10);
        assertThat(after.at("/buckets/0/feedback").asInt()).isEqualTo(10);
    }

    @Test
    void countsLiveReviewsAndOnlyTheResultsShownToStaff() {
        review(scenario, ResultOutcome.MET, DAY.plusSeconds(3600));
        var privateResult = createdAt(
                data.result(data.onOtherWork(scenario), ResultOutcome.NOT_MET, DAY.plusSeconds(7200)),
                DAY.plusSeconds(7200));
        data.mark(
                privateResult,
                ResultMarkKind.INCORRECT,
                Objects.requireNonNull(scenario.account().getId()));

        var overview = body("/overview" + ONE_DAY + "&liveOnly=true");
        var list = body(ONE_DAY + "&itemKind=scm.pull_request&status=COMPLETE&liveOnly=true");

        // An item revision is listed at its creation time.
        assertThat(list.path("totalElements").asInt()).isEqualTo(2);
        assertThat(list.at("/content/0/id").asString())
                .isEqualTo(privateResult.getReviewId().toString());
        assertThat(list.at("/content/0/createdAt").asString())
                .isEqualTo(DAY.plusSeconds(7200).toString());
        assertThat(overview.at("/reviews/complete").asInt()).isEqualTo(2);
        assertThat(overview.at("/buckets/0/reviews").asInt()).isEqualTo(2);
        assertThat(overview.at("/workKinds/scm.pull_request").asInt()).isEqualTo(2);
        assertThat(overview.at("/buckets/0/results").asInt()).isOne();
        assertThat(overview.at("/results/met").asInt()).isOne();
        assertThat(overview.at("/results/notMet").asInt()).isZero();
        assertThat(overview.at("/resultsMarkedIncorrect").asInt()).isZero();
        assertThat(overview.at("/practices/0/results/notMet").asInt()).isZero();
        assertThat(overview.at("/practices/0/resultsMarkedIncorrect").asInt()).isZero();
    }

    @Test
    void shouldCombineFeedbackReasonsThatStaffReadAsOne() {
        var result = review(scenario, ResultOutcome.MET, DAY.plusSeconds(3600));
        var rows = new BoardReviewRows(jdbc);
        for (String reason : List.of("REACTED_DISAGREE", "NOTHING_NEW")) {
            rows.feedback(result.getReviewId(), result, "PRACTICE_PAGE", "WITHHELD", reason, false);
        }

        var overview = body("/overview" + ONE_DAY);

        assertThat(overview.at("/feedback/withheld").asInt()).isEqualTo(2);
        assertThat(overview.path("withheldFeedback").size()).isOne();
        assertThat(overview.at("/withheldFeedback/NOT_SENT_AGAIN").asInt()).isEqualTo(2);
    }

    @Test
    void shouldCountEachPieceFromTheSameReview() {
        var result = review(scenario, ResultOutcome.MET, DAY.plusSeconds(3600));
        var rows = new BoardReviewRows(jdbc);
        IntStream.range(0, 5)
                .forEach(i -> rows.feedback(result.getReviewId(), result, "PRACTICE_PAGE", "DELIVERED", null, true));

        var overview = body("/overview" + ONE_DAY);

        assertThat(overview.at("/feedback/delivered").asInt()).isEqualTo(5);
        assertThat(overview.at("/buckets/0/feedback").asInt()).isEqualTo(5);
    }

    @Test
    void shouldShowTheCountOfMarkedResultsWithOneUnmarkedResult() {
        long developer = Objects.requireNonNull(scenario.account().getId());
        var result = review(scenario, ResultOutcome.NOT_MET, DAY.plusSeconds(3600));
        data.mark(result, ResultMarkKind.INCORRECT, developer);
        review(data.onOtherWork(scenario), ResultOutcome.NOT_MET, DAY.plusSeconds(3700));

        var overview = body("/overview" + ONE_DAY);

        assertThat(overview.at("/results/notMet").asInt()).isEqualTo(2);
        assertThat(overview.at("/resultsMarkedIncorrect").asInt()).isOne();
        assertThat(overview.at("/practices/0/resultsMarkedIncorrect").asInt()).isOne();
    }

    @Test
    void shouldSnapTheOverviewWindowToUtcDaysAndStartBucketsAtUtcMidnight() {
        IntStream.range(0, 5)
                .forEach(i -> review(data.onOtherWork(scenario), ResultOutcome.MET, DAY.plusSeconds(3600L + i)));

        var overview = body("/overview?from=2026-03-10T10:00:00Z&to=2026-03-10T11:00:00Z&zone=Pacific/Kiritimati");

        assertThat(overview.get("from").asString()).isEqualTo("2026-03-10T00:00:00Z");
        assertThat(overview.get("to").asString()).isEqualTo("2026-03-11T00:00:00Z");
        assertThat(overview.at("/buckets/0/start").asString()).isEqualTo("2026-03-10T00:00:00Z");
        assertThat(overview.at("/reviews/complete").asInt()).isEqualTo(5);
    }

    @Test
    void shouldCountEachPracticesOutcomesInTheHourTheyWereRecorded() {
        var other = otherPractice("check-sources");
        review(scenario, ResultOutcome.MET, DAY.plusSeconds(3599));
        review(other, ResultOutcome.MET, DAY.plusSeconds(1));
        review(data.onOtherWork(scenario), ResultOutcome.NOT_MET, DAY.plusSeconds(3600));
        review(data.inAnotherWorkspace(scenario), ResultOutcome.MET, DAY.plusSeconds(1));

        var overview = body("/overview" + ONE_DAY + "&bucket=HOUR&liveOnly=true");
        assertThat(overview.get("bucket").asString()).isEqualTo("HOUR");
        var hours = overview.get("buckets");
        assertThat(hours.size()).isEqualTo(24);
        assertThat(hours.at("/0/results").asInt()).isEqualTo(2);
        assertThat(hours.at("/0/breakdown/results/MET").asInt()).isEqualTo(2);
        String slug = scenario.practice().getSlug();
        assertThat(hours.at("/0/breakdown/resultsByPractice/" + slug + "/MET").asInt())
                .isOne();
        assertThat(hours.at("/0/breakdown/resultsByPractice/check-sources/MET").asInt())
                .isOne();
        assertThat(hours.at("/1/start").asString()).isEqualTo("2026-03-10T01:00:00Z");
        assertThat(hours.at("/1/breakdown/resultsByPractice/" + slug + "/NOT_MET")
                        .asInt())
                .isOne();
        assertThat(hours.at("/23/results").asInt()).isZero();

        var listed = body("?from=" + DAY + "&to=" + DAY.plusSeconds(3600) + "&liveOnly=true");
        assertThat(listed.get("totalElements").asInt())
                .isEqualTo(hours.at("/0/reviews").asInt())
                .isEqualTo(2);
    }

    @Test
    void shouldKeepDailyCountsForAYearAndAllTimeWithoutChangingTheReportDefault() {
        review(scenario, ResultOutcome.MET, DAY);
        String year = "/overview?from=2026-03-10T00:00:00Z&to=2027-03-10T00:00:00Z";
        assertThat(body(year).get("bucket").asString()).isEqualTo("MONTH");
        var daily = body(year + "&bucket=DAY");
        assertThat(daily.get("buckets").size()).isEqualTo(365);
        assertThat(daily.at("/buckets/0/results").asInt()).isOne();
        assertThat(daily.at("/buckets/364/reviews").asInt()).isZero();
        var all = body("/overview?allTime=true&bucket=DAY&to=2026-06-08T00:00:00Z");
        assertThat(all.get("buckets").size()).isEqualTo(90);
        assertThat(all.at("/buckets/0/results").asInt()).isOne();
    }

    @Test
    void shouldTimeOneReviewInAPeriod() {
        timed(scenario, DAY.plusSeconds(3600));

        var timing = body("/timing" + ONE_DAY);

        for (var stage : List.of("asked", "queue", "finished")) {
            assertThat(timing.at("/" + stage + "/count").asInt()).as(stage).isOne();
            assertThat(timing.at("/" + stage + "/medianSeconds").isNumber())
                    .as(stage)
                    .isTrue();
            assertThat(timing.at("/" + stage + "/p90Seconds").isNumber())
                    .as(stage)
                    .isTrue();
        }
        assertThat(timing.get("finishedShares").isObject()).isTrue();
        assertThat(timing.get("totalShares").isNull()).isTrue();
    }

    @Test
    void shouldGiveTheTimingFiguresForFiveReviewsInAPeriodAndSnapItsWindow() {
        IntStream.range(0, 5).forEach(i -> timed(data.onOtherWork(scenario), DAY.plusSeconds(3600L + i)));

        var timing = body("/timing?from=2026-03-10T10:00:00Z&to=2026-03-10T11:00:00Z");

        assertThat(timing.get("from").asString()).isEqualTo("2026-03-10T00:00:00Z");
        assertThat(timing.get("to").asString()).isEqualTo("2026-03-11T00:00:00Z");
        for (var stage : List.of("asked", "queue", "finished")) {
            assertThat(timing.at("/" + stage + "/count").asInt()).as(stage).isEqualTo(5);
            assertThat(timing.at("/" + stage + "/medianSeconds").isNumber())
                    .as(stage)
                    .isTrue();
            assertThat(timing.at("/" + stage + "/p90Seconds").isNumber())
                    .as(stage)
                    .isTrue();
        }
        assertThat(timing.get("finishedShares").isNull()).isFalse();
    }

    @Test
    void shouldCountTheWaitingReviewOnlyInTheStagesItReached() {
        IntStream.range(0, 5).forEach(i -> timed(data.onOtherWork(scenario), DAY.plusSeconds(3600L + i)));
        long developer = Objects.requireNonNull(scenario.account().getId());
        data.activeReview(scenario, developer, ReviewStatus.QUEUED, DAY.plusSeconds(7200), developer);

        var timing = body("/timing" + ONE_DAY);

        assertThat(timing.at("/asked/count").asInt()).isEqualTo(6);
        assertThat(timing.at("/asked/medianSeconds").isNumber()).isTrue();
        assertThat(timing.at("/finished/count").asInt()).isEqualTo(5);
    }

    @Test
    void shouldCountEachWindowIndependently() {
        IntStream.range(0, 5).forEach(i -> timed(data.onOtherWork(scenario), DAY.plusSeconds(3600L + i)));
        timed(scenario, DAY.plusSeconds(90_000));

        var oneDay = body("/timing" + ONE_DAY);
        var twoDays = body("/timing?from=2026-03-10T00:00:00Z&to=2026-03-12T00:00:00Z");

        assertThat(oneDay.at("/finished/count").asInt()).isEqualTo(5);
        assertThat(twoDays.at("/finished/count").asInt()).isEqualTo(6);
    }

    @Test
    void shouldMeasureCompletionWhenOneReviewRunsPastPublicAcceptance() {
        IntStream.range(0, 5).forEach(i -> timedWithComment(data.onOtherWork(scenario), i == 0 ? 60 : 0));

        var timing = body("/timing" + ONE_DAY);

        assertThat(timing.at("/totalShares/queue").isNumber()).isTrue();
        assertThat(timing.at("/finished/count").asInt()).isEqualTo(5);
        assertThat(timing.get("finishedShares").isObject()).isTrue();
        assertThat(timing.get("finishedSharesUnavailable").isNull()).isTrue();
    }

    @Test
    void shouldShowBothShareSetsWhenFiveReviewsRunPastPublicAcceptance() {
        IntStream.range(0, 5).forEach(i -> timedWithComment(data.onOtherWork(scenario), 60));

        var timing = body("/timing" + ONE_DAY);

        assertThat(timing.at("/totalShares/queue").asDouble()).isPositive();
        assertThat(timing.at("/finishedShares/queue").asDouble())
                .isPositive()
                .isLessThan(timing.at("/totalShares/queue").asDouble());
        assertThat(timing.get("finishedSharesUnavailable").isNull()).isTrue();
    }

    private Result review(Scenario of, ResultOutcome outcome, Instant at) {
        return createdAt(data.operationalResult(of, outcome, at), at);
    }

    private Result createdAt(Result result, Instant at) {
        jdbc.sql("UPDATE review SET created_at = :at, completed_at = :completed WHERE id = :id")
                .param("at", Timestamp.from(at))
                .param("completed", Timestamp.from(at.plusSeconds(600)))
                .param("id", result.getReviewId())
                .update();
        return result;
    }

    /** A completed review whose one run waited thirty seconds and then started. */
    private void timed(Scenario of, Instant at) {
        var result = review(of, ResultOutcome.MET, at);
        var job = data.job(result, at.plusSeconds(30), 0);
        jdbc.sql("UPDATE review_job SET started_at = :started, completed_at = :completed WHERE id = :id")
                .param("started", Timestamp.from(at.plusSeconds(60)))
                .param("completed", Timestamp.from(at.plusSeconds(600)))
                .param("id", job)
                .update();
    }

    private void timedWithComment(Scenario of, int secondsPastAcceptance) {
        var at = DAY.plusSeconds(3600);
        var accepted = at.plusSeconds(150);
        var completed = accepted.plusSeconds(secondsPastAcceptance);
        var result = data.result(of, ResultOutcome.MET, at, accepted);
        var job = data.job(result, at.plusSeconds(30), 0);
        jdbc.sql("UPDATE review SET completed_at = :completed WHERE id = :id")
                .param("completed", Timestamp.from(completed))
                .param("id", result.getReviewId())
                .update();
        JdbcClient.create(PostgreSQLTestContainer.ownerJdbc())
                .sql("INSERT INTO composition_record (id, workspace_id, review_id, public_review_at)"
                        + " SELECT gen_random_uuid(), workspace_id, id, :accepted FROM review WHERE id = :id")
                .param("accepted", Timestamp.from(accepted))
                .param("id", result.getReviewId())
                .update();
        jdbc.sql("UPDATE review_job SET started_at = :started, completed_at = :completed WHERE id = :id")
                .param("started", Timestamp.from(at.plusSeconds(60)))
                .param("completed", Timestamp.from(completed))
                .param("id", job)
                .update();
        var rows = new BoardReviewRows(jdbc);
        rows.postedCopy(result, rows.feedback(result.getReviewId(), result, "ON_WORK", "DELIVERED", null, true));
    }

    private void reviewWithFeedback(Scenario of, ResultOutcome outcome, Instant at) {
        var result = review(of, outcome, at);
        new BoardReviewRows(jdbc).feedback(result.getReviewId(), result, "PRACTICE_PAGE", "DELIVERED", null, true);
    }

    private Scenario otherPractice(String slug) {
        var practice = versions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                slug,
                new ItemKind("scm.pull_request"),
                DefinitionTestFixtures.definition(),
                null,
                0,
                Objects.requireNonNull(scenario.account().getId())));
        return new Scenario(scenario.workspace(), scenario.account(), practice, scenario.item());
    }

    private JsonNode body(String path) {
        return Objects.requireNonNull(http.get()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews" + path)
                .headers(headers -> headers.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }
}
