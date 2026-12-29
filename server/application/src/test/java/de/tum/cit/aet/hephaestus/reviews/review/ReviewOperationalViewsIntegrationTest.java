package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueueJob;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueueSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingStage;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingSums;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

class ReviewOperationalViewsIntegrationTest extends BaseIntegrationTest {
    private static final Instant FROM = Instant.parse("2026-03-10T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-03-13T00:00:00Z");
    private static final String RANGE = "?from=2026-03-10T00:00:00Z&to=2026-03-13T00:00:00Z";

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JdbcTemplate jdbcTemplate;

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
        data.operationalResult(data.onOtherWork(scenario), ResultOutcome.MET, FROM.minusSeconds(1));
        for (int i = 0; i < 5; i++) {
            data.operationalResult(data.onOtherWork(scenario), ResultOutcome.MET, FROM.plusSeconds(i));
            var marked = data.operationalResult(
                    data.onOtherWork(scenario), ResultOutcome.NOT_MET, FROM.plusSeconds(3600 + i));
            data.mark(marked, ResultMarkKind.INCORRECT, scenarioAccountId);
        }
        data.operationalResult(data.onOtherWork(scenario), ResultOutcome.COULD_NOT_DETERMINE, TO);
        data.operationalResult(data.scenario(), ResultOutcome.DOES_NOT_APPLY, FROM);
        get("/overview" + RANGE)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.reviews.complete")
                .isEqualTo(10)
                .jsonPath("$.workKinds['scm.pull_request']")
                .isEqualTo(10)
                .jsonPath("$.results.met")
                .isEqualTo(5)
                .jsonPath("$.results.notMet")
                .isEqualTo(5)
                .jsonPath("$.results.doesNotApply")
                .isEqualTo(0)
                .jsonPath("$.results.couldNotDetermine")
                .isEqualTo(0)
                .jsonPath("$.resultsMarkedIncorrect")
                .isEqualTo(5)
                .jsonPath("$.practices.length()")
                .isEqualTo(1)
                .jsonPath("$.buckets[0].breakdown.reviews.COMPLETE")
                .isEqualTo(10)
                .jsonPath("$.buckets[0].breakdown.workKinds['scm.pull_request']")
                .isEqualTo(10)
                .jsonPath("$.buckets[0].breakdown.results.NOT_MET")
                .isEqualTo(5)
                .jsonPath("$.buckets[0].reviews")
                .isEqualTo(10);
    }

    @Test
    void shouldRejectUnknownIntervalsAndHourlyRequestsThatCoverSeveralUtcDays() {
        get("/overview" + RANGE + "&bucket=MINUTE").expectStatus().isBadRequest();
        get("/overview" + RANGE + "&bucket=HOUR").expectStatus().isBadRequest();
        get("/overview?bucket=HOUR&from=2026-03-10T23:59:00Z&to=2026-03-11T00:01:00Z")
                .expectStatus()
                .isBadRequest();
    }

    @Test
    void shouldFilterTheReviewListAndItsTabCountByWorkKind() {
        data.operationalResult(scenario, ResultOutcome.MET, FROM.plusSeconds(1));

        get("?itemKind=scm.pull_request")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1);
        get("?itemKind=docs.document")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(0);
        get("/tab-counts?itemKind=docs.document")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.reviews")
                .isEqualTo(0);
    }

    @Test
    void shouldCountReportedFeedbackStatesOnceAndBindPracticeCounts() {
        for (int i = 0; i < 5; i++) {
            var result = data.operationalResult(
                    data.onOtherWork(scenario), ResultOutcome.NOT_MET, FROM.plusSeconds(3600 + i));
            for (var state : FeedbackState.values()) feedback(result, state);
        }
        get("/overview" + RANGE)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.feedback.awaitingApproval")
                .doesNotHaveJsonPath()
                .jsonPath("$.practices[0].feedback.awaitingApproval")
                .doesNotHaveJsonPath()
                .jsonPath("$.feedback.ready")
                .isEqualTo(5)
                .jsonPath("$.feedback.delivered")
                .isEqualTo(5)
                .jsonPath("$.feedback.unconfirmed")
                .isEqualTo(5)
                .jsonPath("$.feedback.withheld")
                .isEqualTo(5)
                .jsonPath("$.feedback.rejected")
                .isEqualTo(5)
                .jsonPath("$.feedback.replaced")
                .isEqualTo(5)
                .jsonPath("$.feedback.failed")
                .isEqualTo(5)
                .jsonPath("$.practices[0].feedback.ready")
                .isEqualTo(5)
                .jsonPath("$.buckets[0].breakdown.feedback.WITHHELD")
                .isEqualTo(5)
                .jsonPath("$.buckets[0].feedback")
                .isEqualTo(40);
    }

    private void feedback(Result result, FeedbackState state) {
        var id = UUID.randomUUID();
        jdbc.sql("INSERT INTO"
                        + " feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,delivered_at,stop_reason)"
                        + " VALUES(:id,:ws,:review,:item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),:developer,'PRACTICE_PAGE',:state,'Confirmed practice"
                        + " feedback.',:at,:delivered,:stop)")
                .param("id", id)
                .param("ws", result.getWorkspaceId())
                .param("review", result.getReviewId())
                .param("item", result.getItemId())
                .param("developer", result.getDeveloperId())
                .param("state", state.name())
                .param("at", Timestamp.from(result.getRecordedAt()))
                .param("delivered", state == FeedbackState.DELIVERED ? Timestamp.from(result.getRecordedAt()) : null)
                .param("stop", state == FeedbackState.WITHHELD ? "COMPOSER_WITHHELD" : null)
                .update();
        jdbc.sql("INSERT INTO text_source(id,workspace_id,feedback_id,person_account_id,result_id,ordinal)"
                        + " VALUES(:id,:ws,:feedback,:developer,:result,0)")
                .param("id", UUID.randomUUID())
                .param("ws", result.getWorkspaceId())
                .param("feedback", id)
                .param("developer", result.getDeveloperId())
                .param("result", result.getId())
                .update();
    }

    @Test
    void shouldOmitWorkWithoutRepositoryAccessAndKeepTheCompletionRate(
            @Autowired TransactionTemplate transactions, @Autowired OwnerScope owners) {
        var result = data.result(scenario, ResultOutcome.MET, FROM, ReviewStatus.RUNNING);
        var jobId = data.job(result);
        RuntimeJobTestData.moveJob(
                jdbcTemplate,
                jobId,
                () -> jdbc.sql("UPDATE review_job SET status='QUEUED',processing_status='NONE',completed_at=NULL WHERE"
                                + " workspace_id=:ws AND id=:id")
                        .param("ws", result.getWorkspaceId())
                        .param("id", jobId)
                        .update());
        when(runtime.queue(eq(scenario.workspace().getId()), any(), eq(5), any()))
                .thenReturn(new ReviewQueueSnapshot(
                        FROM,
                        2,
                        3,
                        FROM.minusSeconds(20),
                        1,
                        List.of(new ReviewQueueJob(
                                jobId,
                                result.getReviewId(),
                                result.getItemId(),
                                ReviewJobStatus.QUEUED,
                                true,
                                FROM,
                                false,
                                null)),
                        4,
                        48));
        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(result.getWorkspaceId());
            jdbcTemplate.update(
                    """
                    INSERT INTO review_occasion(id,event_id,item_id,workspace_id,name,state,reason,occurred_at,decided_at)
                    SELECT id,id,?,?,'test','WAITING','MODEL_UNAVAILABLE',
                           CAST(? AS timestamptz)-hours*interval '1 hour',?
                    FROM (SELECT gen_random_uuid() id,n%8 hours FROM generate_series(1,4000) AS g(n)) items
                    """, result.getItemId(), result.getWorkspaceId(), Timestamp.from(FROM), Timestamp.from(FROM));
        });
        get("/queue?profile=true")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.running")
                .isEqualTo(0)
                .jsonPath("$.waiting")
                .isEqualTo(1)
                .jsonPath("$.heldForBudget")
                .isEqualTo(0)
                .jsonPath("$.profile.flow.verdict")
                .isEqualTo("BLOCKED")
                .jsonPath("$.profile.flow.holds[0].amount")
                .isEqualTo(4000)
                .jsonPath("$.profile.flow.holds[0].hourly.length()")
                .isEqualTo(6)
                .jsonPath("$.profile.flow.holds[0].hourly[0]")
                .isEqualTo(500)
                .jsonPath("$.profile.flow.holds[0].hourly[5]")
                .isEqualTo(500)
                .jsonPath("$.profile.flow.pace[5].timeouts")
                .isEqualTo(0)
                .jsonPath("$.profile.flow.pace[5].failedTimeouts")
                .isEqualTo(0)
                .jsonPath("$.profile.flow.stages[0].amount")
                .isEqualTo(1)
                .jsonPath("$.profile.flow.stages[0].aboveUsual")
                .doesNotExist()
                .jsonPath("$.profile.flow.pace.length()")
                .isEqualTo(6)
                .jsonPath("$.profile.groups[0].state")
                .isEqualTo("WAITING")
                .jsonPath("$.profile.groups[0].operation")
                .isEqualTo("REVIEW")
                .jsonPath("$.profile.groups[0].amount")
                .isEqualTo(1)
                .jsonPath("$.profile.next.length()")
                .isEqualTo(0)
                .jsonPath("$.finishedPerHourLastDay")
                .isEqualTo(2.0)
                .jsonPath("$.head")
                .isEmpty();
    }

    @Test
    void shouldExposeAnEmptyQueueWithRequiredNullWaitingClock() {
        when(runtime.queue(eq(scenario.workspace().getId()), any(), eq(5), any()))
                .thenReturn(new ReviewQueueSnapshot(FROM, 0, 0, null, 0, List.of(), 0, 0));
        get("/queue")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.waiting")
                .isEqualTo(0)
                .jsonPath("$.head.length()")
                .isEqualTo(0)
                .jsonPath("$.profile")
                .value(value -> assertThat(value).isNull())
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
                        0,
                        8,
                        5));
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
                .isEqualTo(6)
                .jsonPath("$.feedbackWithheldAsMerged")
                .isEqualTo(8);
    }

    /** A stage, a part of the shares and a merge count each count reviews, not measurements. */
    @Test
    void shouldShowMeasuredTimingsWithFewerThanFiveReviews() {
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
                        0,
                        12,
                        4));
        get("/timing" + RANGE)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.queue.count")
                .isEqualTo(9)
                .jsonPath("$.queue.medianSeconds")
                .isEqualTo(10.0)
                .jsonPath("$.queue.p90Seconds")
                .isEqualTo(20.0)
                .jsonPath("$.totalShares.queue")
                .isEqualTo(0.2)
                .jsonPath("$.finishedShares.model")
                .isEqualTo(0.4)
                .jsonPath("$.waitingLong")
                .isEqualTo(1)
                .jsonPath("$.finishedAfterMerge")
                .isEqualTo(7)
                // One review finished after the merge that the merge did not start.
                .jsonPath("$.finishedAfterMergeStartedByMerge")
                .isEqualTo(6)
                .jsonPath("$.feedbackWithheldAsMerged")
                .isEqualTo(12);
    }

    @Test
    void shouldStartAnAllTimeTimingAtTheFirstRetainedReviewsUtcDay() {
        var firstDay = FROM.minusSeconds(500L * 86400);
        data.result(scenario, ResultOutcome.MET, firstDay.plusSeconds(3600));
        when(runtime.timing(eq(scenario.workspace().getId()), eq(firstDay), eq(TO), any()))
                .thenReturn(new ReviewTimingSnapshot(Map.of(), null, null, 0, 0, 0, 0, 0, 0, 0));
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
