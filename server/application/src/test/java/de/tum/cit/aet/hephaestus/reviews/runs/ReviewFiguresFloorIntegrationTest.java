package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Outcome;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardAnswerRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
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
    private PublishedCriteria published;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient fixtureRows;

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
        reviewWithFeedback(scenario, DAY.plusSeconds(3600));

        var overview = body("/overview" + ONE_DAY);

        for (var figure : List.of(
                "/reviews/complete",
                "/reviews/failed",
                "/checks",
                "/disputedAnswers",
                "/feedback",
                "/buckets/0/reviews",
                "/buckets/0/checks",
                "/buckets/0/feedback",
                "/practices/0/checks",
                "/practices/0/disputedAnswers",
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
    void shouldCountBoardRunsInTheOverviewButNotWhatTheyFound() {
        long developer = Objects.requireNonNull(scenario.account().getId());
        // Five of each audience so the floor cannot hide a board answer or its dispute.
        for (int i = 0; i < 5; i++) {
            var at = DAY.plusSeconds(3600L + i);
            data.answered(data.onOtherWork(scenario), at, ReviewAudience.OPERATIONAL);
            var board = data.answered(data.onOtherWork(scenario), at, ReviewAudience.BOARD);
            dispute(board, developer);
        }

        var overview = body("/overview" + ONE_DAY);

        assertThat(overview.path("reviews").path("complete").asInt()).isEqualTo(10);
        assertThat(overview.path("checks").path("notMet").asInt()).isEqualTo(5);
        assertThat(overview.path("disputedAnswers").isInt()).isTrue();
        assertThat(overview.path("disputedAnswers").asInt()).isZero();
    }

    @Test
    void shouldGiveTheOverviewFiguresForFiveReviewsInAPeriod() {
        IntStream.range(0, 5).forEach(i -> reviewWithFeedback(data.onOtherWork(scenario), DAY.plusSeconds(3600L + i)));

        var overview = body("/overview" + ONE_DAY);

        assertThat(overview.at("/reviews/complete").asInt()).isEqualTo(5);
        assertThat(overview.at("/reviews/failed").isInt()).isTrue();
        assertThat(overview.at("/reviews/failed").asInt()).isZero();
        assertThat(overview.at("/checks/notMet").asInt()).isEqualTo(5);
        assertThat(overview.at("/checks/met").asInt()).isZero();
        assertThat(overview.at("/disputedAnswers").asInt()).isZero();
        assertThat(overview.at("/feedback/delivered").asInt()).isEqualTo(5);
        assertThat(overview.at("/buckets/0/reviews").asInt()).isEqualTo(5);
        assertThat(overview.at("/buckets/0/checks").asInt()).isEqualTo(5);
        assertThat(overview.at("/buckets/0/feedback").asInt()).isEqualTo(5);
        assertThat(overview.at("/practices/0/checks/notMet").asInt()).isEqualTo(5);
        assertThat(overview.at("/practices/0/feedback/delivered").asInt()).isEqualTo(5);
    }

    /** Two windows that differ by one review give its outcome away, so each counted check is one staff can open. */
    @Test
    void shouldKeepAPersonalCheckOutOfEveryFigureThatCouldGiveItsOutcomeAway() {
        IntStream.range(0, 5).forEach(i -> reviewWithFeedback(data.onOtherWork(scenario), DAY.plusSeconds(3600L + i)));
        var before = body("/overview" + ONE_DAY);

        var at = DAY.plusSeconds(7200);
        IntStream.range(0, 5).forEach(i -> {
            var practice = i == 0 ? otherPractice("personal-only") : scenario;
            var personal = data.answered(data.onOtherWork(practice), at, ReviewAudience.PERSONAL);
            dispute(personal, Objects.requireNonNull(scenario.account().getId()));
            data.commentAt(personal, at);
        });
        var after = body("/overview" + ONE_DAY);

        for (var figure : List.of(
                "/checks", "/disputedAnswers", "/practices", "/buckets/0/checks", "/feedback", "/buckets/0/feedback"))
            assertThat(after.at(figure)).as(figure).isEqualTo(before.at(figure));
        assertThat(after.at("/checks/notMet").asInt()).isEqualTo(5);
        assertThat(after.at("/feedback/delivered").asInt()).isEqualTo(5);
        assertThat(after.at("/reviews/complete").asInt()).isEqualTo(10);
    }

    /** A zero in a row of four reviews tells what none of them found, so personal reviews must not lift the row. */
    @Test
    void shouldNotLetPersonalReviewsLiftAPracticeRowOverItsFloor() {
        IntStream.range(0, 4).forEach(i -> review(data.onOtherWork(scenario), Outcome.MET, DAY.plusSeconds(3600L + i)));
        var at = DAY.plusSeconds(7200);
        IntStream.range(0, 5)
                .forEach(i -> data.answered(
                        data.onOtherWork(scenario),
                        at,
                        at,
                        ReviewAudience.PERSONAL,
                        Outcome.MET,
                        List.of(scenario.practice())));
        var busy = otherPractice("busy-practice");
        IntStream.range(0, 5).forEach(i -> review(data.onOtherWork(busy), Outcome.MET, DAY.plusSeconds(3700L + i)));

        var overview = body("/overview" + ONE_DAY);

        var practices = overview.get("practices");
        assertSoftly(softly -> {
            // The total minus the shown five would give the four away, so the total is withheld with the row.
            softly.assertThat(overview.at("/checks/met").isNull())
                    .as("total withheld")
                    .isTrue();
            softly.assertThat(slugs(practices))
                    .as("withheld row last")
                    .containsExactly(busy.practice().key(), scenario.practice().key());
            softly.assertThat(row(practices, busy).at("/checks/met").asInt())
                    .as("busy row")
                    .isEqualTo(5);
            softly.assertThat(row(practices, scenario).path("checks").isNull())
                    .as("small row withheld")
                    .isTrue();
        });
    }

    @Test
    void shouldWithholdASingleCellReadFromFewerThanFiveReviewsInsideAShownGroup() {
        IntStream.range(0, 5).forEach(i -> review(data.onOtherWork(scenario), Outcome.MET, DAY.plusSeconds(3600L + i)));
        review(data.onOtherWork(scenario), Outcome.NOT_MET, DAY.plusSeconds(7200));

        var overview = body("/overview" + ONE_DAY);

        assertThat(overview.at("/checks/met").asInt()).isEqualTo(5);
        assertThat(overview.at("/checks/notMet").isNull()).isTrue();
        assertThat(overview.at("/checks/doesNotApply").asInt()).isZero();
        assertThat(overview.at("/buckets/0/checks").isNull()).isTrue();
        assertThat(overview.at("/practices/0/checks/met").asInt()).isEqualTo(5);
        assertThat(overview.at("/practices/0/checks/notMet").isNull()).isTrue();
    }

    @Test
    void shouldSortWithheldPracticeRowsAfterTheShownRowsAsOneGroup() {
        // The scenario's own practice is created first and has one review, so its row would lead.
        review(scenario, Outcome.MET, DAY.plusSeconds(3600));
        var busy = otherPractice("zz-busy-practice");
        IntStream.range(0, 5).forEach(i -> review(data.onOtherWork(busy), Outcome.MET, DAY.plusSeconds(3700L + i)));

        var practices = body("/overview" + ONE_DAY).get("practices");

        assertThat(slugs(practices))
                .containsExactly(busy.practice().key(), scenario.practice().key());
        assertThat(practices.get(1).get("checks").isNull()).isTrue();
    }

    @Test
    void shouldWithholdOnlyThePracticeWithASmallUndisputedRemainderAndItsContainingTotals() {
        long developer = Objects.requireNonNull(scenario.account().getId());
        IntStream.range(0, 5).forEach(i -> {
            var check = review(data.onOtherWork(scenario), Outcome.NOT_MET, DAY.plusSeconds(3600L + i));
            dispute(check, developer);
        });
        review(scenario, Outcome.NOT_MET, DAY.plusSeconds(3700));
        var other = otherPractice("independent-practice");
        IntStream.range(0, 20).forEach(i -> review(data.onOtherWork(other), Outcome.MET, DAY.plusSeconds(3800L + i)));

        var overview = body("/overview" + ONE_DAY);

        assertThat(overview.get("checks").isNull()).isTrue();
        assertThat(overview.at("/buckets/0/checks").isNull()).isTrue();
        for (var practice : overview.get("practices")) {
            if (practice.path("practiceSlug").asString().equals(other.practice().key())) {
                assertThat(practice.at("/checks/met").asInt()).isEqualTo(20);
            } else {
                assertThat(practice.path("checks").isNull()).isTrue();
                assertThat(practice.path("disputedAnswers").asInt()).isEqualTo(5);
            }
        }
        assertThat(slugs(overview.get("practices")))
                .containsExactlyInAnyOrder(
                        scenario.practice().key(), other.practice().key());
    }

    @Test
    void shouldSnapTheOverviewWindowToUtcDaysAndStartBucketsAtUtcMidnight() {
        IntStream.range(0, 5).forEach(i -> review(data.onOtherWork(scenario), Outcome.MET, DAY.plusSeconds(3600L + i)));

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

    private Review review(Scenario of, Outcome outcome, Instant at) {
        var review = data.answered(of, at, at, ReviewAudience.OPERATIONAL, outcome, List.of(of.practice()));
        fixtureRows
                .sql("UPDATE review SET completed_at=:completed WHERE id=:id")
                .param("completed", Timestamp.from(at.plusSeconds(600)))
                .param("id", review.getId())
                .update();
        return review;
    }

    private void dispute(Review review, long developer) {
        fixtureRows
                .sql("""
                INSERT INTO reviews.dispute(id,workspace_id,check_id,about,created_by_id)
                VALUES (gen_random_uuid(),:ws,:answer,'ANSWER',:developer)
                """)
                .param("ws", review.getWorkspaceId())
                .param("answer", BoardAnswerRows.answerOf(review.getId()))
                .param("developer", developer)
                .update();
    }

    /** A completed review whose one run waited thirty seconds and then started. */
    private void timed(Scenario of, Instant at) {
        var check = review(of, Outcome.MET, at);
        data.run(check.getWorkspaceId(), check.getId(), at.plusSeconds(30), at.plusSeconds(60), at.plusSeconds(600));
    }

    private void timedWithComment(Scenario of, int secondsPastAcceptance) {
        var at = DAY.plusSeconds(3600);
        var accepted = at.plusSeconds(150);
        var completed = accepted.plusSeconds(secondsPastAcceptance);
        var check = data.answered(of, at, accepted, ReviewAudience.PERSONAL, Outcome.MET, List.of(of.practice()));
        data.run(check.getWorkspaceId(), check.getId(), at.plusSeconds(30), at.plusSeconds(60), completed);
        fixtureRows
                .sql("UPDATE review SET completed_at = :completed WHERE id = :id")
                .param("completed", Timestamp.from(completed))
                .param("id", check.getId())
                .update();
        JdbcClient.create(PostgreSQLTestContainer.ownerJdbc())
                .sql("UPDATE review SET work_feedback_at = :accepted WHERE id = :id")
                .param("accepted", Timestamp.from(accepted))
                .param("id", check.getId())
                .update();
    }

    /** A review that found a problem, and the comment on the work about it. */
    private void reviewWithFeedback(Scenario of, Instant at) {
        data.commentAt(review(of, Outcome.NOT_MET, at), at);
    }

    private Scenario otherPractice(String slug) {
        var practice = published.practiceInUse(scenario.workspace().getId(), slug);
        return new Scenario(scenario.workspace(), scenario.account(), practice, scenario.item());
    }

    private static List<String> slugs(JsonNode practices) {
        return StreamSupport.stream(practices.spliterator(), false)
                .map(row -> row.get("practiceSlug").asString())
                .toList();
    }

    private static JsonNode row(JsonNode practices, Scenario of) {
        return practices.get(slugs(practices).indexOf(of.practice().key()));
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
