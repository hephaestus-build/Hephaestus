package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Outcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewQueueJob;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewQueueSnapshot;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewTimingSnapshot;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewTimingStage;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewTimingSums;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardAnswerRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;

class ReviewOperationalViewsIntegrationTest extends BaseIntegrationTest {
    private static final Instant FROM = Instant.parse("2026-03-10T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-03-13T00:00:00Z");
    private static final String RANGE = "?from=2026-03-10T00:00:00Z&to=2026-03-13T00:00:00Z";

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    @FixtureSql.Rows
    JdbcClient jdbc;

    @Autowired
    WebTestClient http;

    @MockitoBean
    ReviewRuntimeQuery runtime;

    ReviewIntegrationData.Scenario scenario;

    long scenarioAccountId;

    @BeforeEach
    void setup() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        scenarioAccountId = Objects.requireNonNull(scenario.account().getId());
    }

    private WebTestClient.ResponseSpec get(String path) {
        return http.get()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews" + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange();
    }

    @Test
    void shouldCountActualProductRowsWithinTheHalfOpenRangeAndWorkspace() {
        answered(data.onOtherWork(scenario), Outcome.MET, FROM.minusSeconds(1));
        for (int i = 0; i < 5; i++) {
            answered(data.onOtherWork(scenario), Outcome.MET, FROM.plusSeconds(i));
            var disputed = answered(data.onOtherWork(scenario), Outcome.NOT_MET, FROM.plusSeconds(3600 + i));
            data.disputeAnswer(
                    disputed.getWorkspaceId(), BoardAnswerRows.answerOf(disputed.getId()), scenarioAccountId);
        }
        answered(data.onOtherWork(scenario), Outcome.NOT_MET, TO);
        answered(data.scenario(), Outcome.NOT_MET, FROM);
        get("/overview" + RANGE)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.reviews.complete")
                .isEqualTo(10)
                .jsonPath("$.checks.met")
                .isEqualTo(5)
                .jsonPath("$.checks.notMet")
                .isEqualTo(5)
                .jsonPath("$.checks.doesNotApply")
                .isEqualTo(0)
                .jsonPath("$.checks.couldNotDetermine")
                .isEqualTo(0)
                .jsonPath("$.disputedAnswers")
                .isEqualTo(5)
                .jsonPath("$.practices.length()")
                .isEqualTo(1)
                .jsonPath("$.buckets[0].reviews")
                .isEqualTo(10);
    }

    private Review answered(ReviewIntegrationData.Scenario on, Outcome outcome, Instant at) {
        return data.answered(on, at, at, ReviewAudience.OPERATIONAL, outcome, List.of(on.practice()));
    }

    @Test
    void shouldCountEachCommentOnTheWorkOnceAndBindPracticeCounts() {
        for (int i = 0; i < 5; i++) {
            var check =
                    data.operationalCheck(data.onOtherWork(scenario), CheckOutcome.NOT_MET, FROM.plusSeconds(3600 + i));
            data.commentAt(check, check.getRecordedAt());
        }
        get("/overview" + RANGE)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.feedback.awaitingApproval")
                .doesNotHaveJsonPath()
                .jsonPath("$.practices[0].feedback.awaitingApproval")
                .doesNotHaveJsonPath()
                .jsonPath("$.feedback.delivered")
                .isEqualTo(5)
                .jsonPath("$.practices[0].feedback.delivered")
                .isEqualTo(5)
                .jsonPath("$.buckets[0].feedback")
                .isEqualTo(5);
    }

    @Test
    void shouldExposeRealQueueReferencesAndTheEstablishedCompletionRate() {
        var check = data.check(scenario, CheckOutcome.MET, FROM, ReviewStatus.RUNNING);
        var run = UUID.randomUUID();
        when(runtime.queue(eq(scenario.workspace().getId()), any(), eq(5), any()))
                .thenReturn(new ReviewQueueSnapshot(
                        FROM,
                        2,
                        3,
                        FROM.minusSeconds(20),
                        List.of(new ReviewQueueJob(
                                run, check.getReviewId(), check.getItemId(), ReviewJobStatus.QUEUED, FROM)),
                        4,
                        48));
        get("/queue")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.running")
                .isEqualTo(2)
                .jsonPath("$.waiting")
                .isEqualTo(3)
                .jsonPath("$.finishedPerHourLastDay")
                .isEqualTo(2.0)
                .jsonPath("$.head[0].reviewId")
                .isEqualTo(check.getReviewId().toString())
                .jsonPath("$.head[0].item.id")
                .isEqualTo(Long.toString(check.getItemId()));
    }

    @Test
    void shouldExposeAnEmptyQueueWithRequiredNullWaitingClock() {
        when(runtime.queue(eq(scenario.workspace().getId()), any(), eq(5), any()))
                .thenReturn(new ReviewQueueSnapshot(FROM, 0, 0, null, List.of(), 0, 0));
        get("/queue")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.waiting")
                .isEqualTo(0)
                .jsonPath("$.head.length()")
                .isEqualTo(0)
                .jsonPath("$.oldestWaitingSince")
                .value(value -> assertThat(value).isNull());
    }

    @Test
    void shouldKeepPublicAndFinishedTimingPopulationsSeparateOnTheWire() {
        when(runtime.timing(eq(scenario.workspace().getId()), eq(FROM), eq(TO), any()))
                .thenReturn(new ReviewTimingSnapshot(
                        Map.of(
                                "ASKED",
                                new ReviewTimingStage(6, 6, 0, 10.0, 20.0),
                                "TOTAL",
                                new ReviewTimingStage(5, 5, 0, 100.0, 100.0),
                                "FINISHED",
                                new ReviewTimingStage(7, 7, 0, 200.0, 300.0)),
                        new ReviewTimingSums(10, 20, 30, 20, 0, 20.0, 5),
                        new ReviewTimingSums(20, 20, 60, 80, 20, null, 5),
                        5,
                        3,
                        12,
                        6,
                        0));
        get("/timing" + RANGE)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.asked.medianSeconds")
                .isEqualTo(10.0)
                .jsonPath("$.total.count")
                .isEqualTo(5)
                .jsonPath("$.finished.count")
                .isEqualTo(7)
                .jsonPath("$.totalShares.posted")
                .isEqualTo(0.2)
                .jsonPath("$.finishedShares.runUnsplit")
                .isEqualTo(0.1)
                .jsonPath("$.waitingLong")
                .isEqualTo(3)
                .jsonPath("$.finishedAfterMerge")
                .isEqualTo(12)
                .jsonPath("$.finishedAfterMergeStartedByMerge")
                .isEqualTo(6);
    }

    /** A stage, a part of the shares and a merge count each count reviews, not measurements. */
    @Test
    void shouldWithholdEachTimingFigureThatFewerThanFiveReviewsGive() {
        when(runtime.timing(eq(scenario.workspace().getId()), eq(FROM), eq(TO), any()))
                .thenReturn(new ReviewTimingSnapshot(
                        Map.of(
                                "QUEUE",
                                new ReviewTimingStage(9, 4, 0, 10.0, 20.0),
                                "TOTAL",
                                new ReviewTimingStage(6, 6, 0, 100.0, 100.0),
                                "FINISHED",
                                new ReviewTimingStage(6, 6, 0, 200.0, 300.0)),
                        new ReviewTimingSums(10, 20, 30, 20, 0, 20.0, 4),
                        new ReviewTimingSums(20, 20, 60, 80, 20, null, 5),
                        0,
                        1,
                        7,
                        6,
                        0));
        get("/timing" + RANGE)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.queue.count")
                .isEmpty()
                .jsonPath("$.queue.medianSeconds")
                .isEmpty()
                .jsonPath("$.queue.p90Seconds")
                .isEmpty()
                .jsonPath("$.totalShares")
                .isEmpty()
                .jsonPath("$.finishedShares.model")
                .isEqualTo(0.4)
                .jsonPath("$.waitingLong")
                .isEqualTo(1)
                .jsonPath("$.finishedAfterMerge")
                .isEmpty()
                // One review finished after the merge that the merge did not start.
                .jsonPath("$.finishedAfterMergeStartedByMerge")
                .isEmpty();
    }

    @Test
    void shouldStartAnAllTimeTimingAtTheFirstRetainedReviewsUtcDay() {
        var firstDay = FROM.minusSeconds(500L * 86400);
        data.check(scenario, CheckOutcome.MET, firstDay.plusSeconds(3600));
        when(runtime.timing(eq(scenario.workspace().getId()), eq(firstDay), eq(TO), any()))
                .thenReturn(new ReviewTimingSnapshot(Map.of(), null, null, 0, 0, 0, 0, 0));
        get("/timing" + RANGE + "&allTime=true")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.from")
                .isEqualTo(firstDay.toString())
                .jsonPath("$.asked.count")
                .isEqualTo(0)
                .jsonPath("$.finished.count")
                .isEqualTo(0);
    }

    @Test
    void shouldRequireWorkspaceAdministrationForEveryOperationalView() {
        jdbc.sql("UPDATE membership SET role='MEMBER' WHERE workspace_id=:ws AND account_id=:account")
                .param("ws", scenario.workspace().getId())
                .param("account", scenarioAccountId)
                .update();
        for (var path : List.of("/overview" + RANGE, "/queue", "/timing" + RANGE))
            get(path).expectStatus().isForbidden().expectBody(Void.class);
    }
}
