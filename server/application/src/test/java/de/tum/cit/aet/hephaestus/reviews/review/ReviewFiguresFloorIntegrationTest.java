package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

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
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;

/**
 * The overview and timing figures count whole UTC days, and a figure read from fewer than five reviews is null (ADR 0125
 * decision 14). Both routes run against real rows.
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
    void shouldWithholdZeroCountsAlongWithOtherCountsInAWithheldGroup() {
        reviewWithFeedback(scenario, ResultOutcome.MET, DAY.plusSeconds(3600));

        var overview = body("/overview" + ONE_DAY);

        for (var figure : List.of(
                "/reviews/complete",
                "/reviews/failed",
                "/results",
                "/resultsMarkedIncorrect",
                "/feedback",
                "/buckets/0/reviews",
                "/buckets/0/results",
                "/buckets/0/feedback",
                "/practices/0/results",
                "/practices/0/resultsMarkedIncorrect",
                "/practices/0/feedback")) {
            assertThat(overview.at(figure).isNull()).as(figure).isTrue();
        }
        assertThat(overview.at("/reviews/queued").isInt()).isTrue();
        assertThat(overview.at("/reviews/queued").asInt()).isZero();
        assertThat(overview.at("/reviews/running").isInt()).isTrue();
        assertThat(overview.at("/reviews/running").asInt()).isZero();
    }

    @Test
    void shouldWithholdZeroBucketCountsWhenTheBucketGroupIsWithheld() {
        timed(scenario, DAY.plusSeconds(3600));

        var overview = body("/overview" + ONE_DAY);

        assertThat(overview.at("/buckets/0/reviews").isNull()).isTrue();
        assertThat(overview.at("/buckets/0/feedback").isNull()).isTrue();
        assertThat(overview.at("/feedback/withheld").isInt()).isTrue();
        assertThat(overview.at("/feedback/withheld").asInt()).isZero();
    }

    @Test
    void shouldGiveTheOverviewFiguresForFiveReviewsInAPeriod() {
        IntStream.range(0, 5)
                .forEach(i ->
                        reviewWithFeedback(data.onOtherWork(scenario), ResultOutcome.MET, DAY.plusSeconds(3600L + i)));

        var overview = body("/overview" + ONE_DAY);

        assertThat(overview.at("/reviews/complete").asInt()).isEqualTo(5);
        assertThat(overview.at("/reviews/failed").isInt()).isTrue();
        assertThat(overview.at("/reviews/failed").asInt()).isZero();
        assertThat(overview.at("/results/met").asInt()).isEqualTo(5);
        assertThat(overview.at("/results/notMet").asInt()).isZero();
        assertThat(overview.at("/resultsMarkedIncorrect").asInt()).isZero();
        assertThat(overview.at("/feedback/delivered").asInt()).isEqualTo(5);
        assertThat(overview.at("/buckets/0/reviews").asInt()).isEqualTo(5);
        assertThat(overview.at("/buckets/0/results").asInt()).isEqualTo(5);
        assertThat(overview.at("/buckets/0/feedback").asInt()).isEqualTo(5);
        assertThat(overview.at("/practices/0/results/met").asInt()).isEqualTo(5);
        assertThat(overview.at("/practices/0/feedback/delivered").asInt()).isEqualTo(5);
    }

    /** Two windows that differ by one review give its outcome away, so each counted observation is one staff can open. */
    @Test
    void shouldKeepAPersonalObservationOutOfEveryFigureThatCouldGiveItsOutcomeAway() {
        IntStream.range(0, 5)
                .forEach(i ->
                        reviewWithFeedback(data.onOtherWork(scenario), ResultOutcome.MET, DAY.plusSeconds(3600L + i)));
        var before = body("/overview" + ONE_DAY);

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

        for (var figure : List.of("/results", "/resultsMarkedIncorrect", "/practices", "/buckets/0/results"))
            assertThat(after.at(figure)).as(figure).isEqualTo(before.at(figure));
        assertThat(after.at("/results/met").asInt()).isEqualTo(5);
        assertThat(after.at("/reviews/complete").asInt()).isEqualTo(10);
        assertThat(after.at("/feedback/delivered").asInt()).isEqualTo(10);
        assertThat(after.at("/buckets/0/feedback").asInt()).isEqualTo(10);
    }

    /** A zero in a row of four reviews tells what none of them found, so personal reviews must not lift the row. */
    @Test
    void shouldNotLetPersonalReviewsLiftAPracticeRowOverItsFloor() {
        IntStream.range(0, 4)
                .forEach(i -> review(data.onOtherWork(scenario), ResultOutcome.MET, DAY.plusSeconds(3600L + i)));
        var at = DAY.plusSeconds(7200);
        IntStream.range(0, 5)
                .forEach(i -> createdAt(data.result(data.onOtherWork(scenario), ResultOutcome.MET, at), at));
        var busy = otherPractice("busy-practice");
        IntStream.range(0, 5)
                .forEach(i -> review(data.onOtherWork(busy), ResultOutcome.MET, DAY.plusSeconds(3700L + i)));

        var overview = body("/overview" + ONE_DAY);

        var practices = overview.get("practices");
        assertSoftly(softly -> {
            // The total minus the shown five would give the four away, so the total is withheld with the row.
            softly.assertThat(overview.at("/results/met").isNull())
                    .as("total withheld")
                    .isTrue();
            softly.assertThat(slugs(practices))
                    .as("withheld row last")
                    .containsExactly(
                            busy.practice().getSlug(), scenario.practice().getSlug());
            softly.assertThat(row(practices, busy).at("/results/met").asInt())
                    .as("busy row")
                    .isEqualTo(5);
            softly.assertThat(row(practices, scenario).path("results").isNull())
                    .as("small row withheld")
                    .isTrue();
        });
    }

    @Test
    void shouldWithholdASingleCellReadFromFewerThanFiveReviewsInsideAShownGroup() {
        IntStream.range(0, 5)
                .forEach(i -> review(data.onOtherWork(scenario), ResultOutcome.MET, DAY.plusSeconds(3600L + i)));
        review(data.onOtherWork(scenario), ResultOutcome.NOT_MET, DAY.plusSeconds(7200));

        var overview = body("/overview" + ONE_DAY);

        assertThat(overview.at("/results/met").asInt()).isEqualTo(5);
        assertThat(overview.at("/results/notMet").isNull()).isTrue();
        assertThat(overview.at("/results/doesNotApply").asInt()).isZero();
        assertThat(overview.at("/buckets/0/results").isNull()).isTrue();
        assertThat(overview.at("/practices/0/results/met").asInt()).isEqualTo(5);
        assertThat(overview.at("/practices/0/results/notMet").isNull()).isTrue();
    }

    @Test
    void shouldCountResultsByTheReviewsBehindThemAndNotByTheirNumber() {
        var result = review(scenario, ResultOutcome.MET, DAY.plusSeconds(3600));
        var rows = new BoardReviewRows(jdbc);
        IntStream.range(0, 5)
                .forEach(i -> rows.feedback(result.getReviewId(), result, "PRACTICE_PAGE", "DELIVERED", null, true));

        var overview = body("/overview" + ONE_DAY);

        assertThat(overview.at("/feedback").isNull()).isTrue();
        assertThat(overview.at("/buckets/0/feedback").isNull()).isTrue();
    }

    @Test
    void shouldSortWithheldPracticeRowsAfterTheShownRowsAsOneGroup() {
        // The scenario's own practice is created first and has one review, so its row would lead.
        review(scenario, ResultOutcome.MET, DAY.plusSeconds(3600));
        var busy = otherPractice("zz-busy-practice");
        IntStream.range(0, 5)
                .forEach(i -> review(data.onOtherWork(busy), ResultOutcome.MET, DAY.plusSeconds(3700L + i)));

        var practices = body("/overview" + ONE_DAY).get("practices");

        assertThat(slugs(practices))
                .containsExactly(busy.practice().getSlug(), scenario.practice().getSlug());
        assertThat(practices.get(1).get("results").isNull()).isTrue();
    }

    @Test
    void shouldWithholdOnlyThePracticeWithASmallUnmarkedRemainderAndItsContainingTotals() {
        long developer = Objects.requireNonNull(scenario.account().getId());
        IntStream.range(0, 5).forEach(i -> {
            var result = review(data.onOtherWork(scenario), ResultOutcome.NOT_MET, DAY.plusSeconds(3600L + i));
            data.mark(result, ResultMarkKind.INCORRECT, developer);
        });
        review(scenario, ResultOutcome.NOT_MET, DAY.plusSeconds(3700));
        var other = otherPractice("independent-practice");
        IntStream.range(0, 20)
                .forEach(i -> review(data.onOtherWork(other), ResultOutcome.MET, DAY.plusSeconds(3800L + i)));

        var overview = body("/overview" + ONE_DAY);

        assertThat(overview.get("results").isNull()).isTrue();
        assertThat(overview.at("/buckets/0/results").isNull()).isTrue();
        for (var practice : overview.get("practices")) {
            if (practice.path("practiceSlug").asString().equals(other.practice().getSlug())) {
                assertThat(practice.at("/results/met").asInt()).isEqualTo(20);
            } else {
                assertThat(practice.path("results").isNull()).isTrue();
                assertThat(practice.path("resultsMarkedIncorrect").asInt()).isEqualTo(5);
            }
        }
        assertThat(slugs(overview.get("practices")))
                .containsExactlyInAnyOrder(
                        scenario.practice().getSlug(), other.practice().getSlug());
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
    void shouldGiveNoTimingFigureForOneReviewInAPeriod() {
        timed(scenario, DAY.plusSeconds(3600));

        var timing = body("/timing" + ONE_DAY);

        for (var stage : List.of("asked", "queue", "finished")) {
            assertThat(timing.at("/" + stage + "/count").isNull()).as(stage).isTrue();
            assertThat(timing.at("/" + stage + "/medianSeconds").isNull())
                    .as(stage)
                    .isTrue();
            assertThat(timing.at("/" + stage + "/p90Seconds").isNull())
                    .as(stage)
                    .isTrue();
        }
        assertThat(timing.get("finishedShares").isNull()).isTrue();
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
    void shouldWithholdTheContainingTimingStageWhenItsRemainderIsSmall() {
        IntStream.range(0, 5).forEach(i -> timed(data.onOtherWork(scenario), DAY.plusSeconds(3600L + i)));
        long developer = Objects.requireNonNull(scenario.account().getId());
        data.activeReview(scenario, developer, ReviewStatus.QUEUED, DAY.plusSeconds(7200), developer);

        var timing = body("/timing" + ONE_DAY);

        assertThat(timing.at("/asked/count").isNull()).isTrue();
        assertThat(timing.at("/asked/medianSeconds").isNull()).isTrue();
        assertThat(timing.at("/finished/count").asInt()).isEqualTo(5);
    }

    @Test
    void shouldApplyTheDocumentedPerResponseScopeOfAdr0125Decision14() {
        IntStream.range(0, 5).forEach(i -> timed(data.onOtherWork(scenario), DAY.plusSeconds(3600L + i)));
        timed(scenario, DAY.plusSeconds(90_000));

        // ADR 0125 decision 14 applies the floor per response, so overlapping windows can differ by one.
        var oneDay = body("/timing" + ONE_DAY);
        var twoDays = body("/timing?from=2026-03-10T00:00:00Z&to=2026-03-12T00:00:00Z");

        assertThat(oneDay.at("/finished/count").asInt()).isEqualTo(5);
        assertThat(twoDays.at("/finished/count").asInt()).isEqualTo(6);
    }

    @Test
    void shouldWithholdCompletionSharesWhenOnlyOneReviewRunsPastPublicAcceptance() {
        IntStream.range(0, 5).forEach(i -> timedWithComment(data.onOtherWork(scenario), i == 0 ? 60 : 0));

        var timing = body("/timing" + ONE_DAY);

        assertThat(timing.at("/totalShares/queue").isNumber()).isTrue();
        assertThat(timing.at("/finished/count").asInt()).isEqualTo(5);
        assertThat(timing.get("finishedShares").isNull()).isTrue();
        assertThat(timing.get("finishedSharesUnavailable").asString()).isEqualTo("WITHHELD");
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

    private static List<String> slugs(JsonNode practices) {
        return StreamSupport.stream(practices.spliterator(), false)
                .map(row -> row.get("practiceSlug").asString())
                .toList();
    }

    private static JsonNode row(JsonNode practices, Scenario of) {
        return practices.get(slugs(practices).indexOf(of.practice().getSlug()));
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
