package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardAnswerRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

class ReviewSummaryControllerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    @Autowired
    @FixtureSql.Rows
    JdbcClient jdbc;

    Scenario scenario;

    long scenarioAccountId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        scenarioAccountId = Objects.requireNonNull(scenario.account().getId());
    }

    String root() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug();
    }

    WebTestClient.ResponseSpec get(String path) {
        return http.get()
                .uri(root() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange();
    }

    @Test
    void summaryUsesDurableReviewIdentity() {
        var r = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        get("/practices/reviews/" + r.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.id")
                .isEqualTo(r.getReviewId().toString())
                .jsonPath("$.item.id")
                .isEqualTo(Long.toString(r.getItemId()));
    }

    @Test
    void usageHasAnExplicitEmptyAttemptListAfterRuntimeExpiry() {
        var r = data.operationalCheck(scenario, CheckOutcome.MET, Instant.now());
        get("/practices/reviews/" + r.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.usage.attempts.length()")
                .isEqualTo(0);
    }

    /** A second call or attempt can show that a practice found something, and that stays with the person (ADR 0125). */
    @Test
    void shouldShowOnlyTheCostAndTheStateOfAPersonalReview() {
        var personal = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        spentOverTwoAttempts(personal);
        jdbc.sql("UPDATE review_practice SET status='WITHHELD',reason='EXECUTION_FAILED' WHERE review_id=:review")
                .param("review", personal.getReviewId())
                .update();

        var read = detail(personal);

        assertThat(new BigDecimal(read.path("cost").path("costUsd").asString())).isEqualByComparingTo("0.30");
        assertThat(read.path("cost").path("priced").asBoolean()).isTrue();
        assertThat(read.get("usage").isNull()).isTrue();
        assertThat(read.get("firstStartedAt").isNull()).isTrue();
        assertThat(read.path("status").asString()).isEqualTo("COMPLETE");
        assertThat(read.path("practices").path(0).path("reason").asString()).isEqualTo("EXECUTION_FAILED");
        get("/practices/reviews?reviewId=" + personal.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].practices[0].practiceSlug")
                .exists()
                .jsonPath("$.content[0].practices[0].script")
                .doesNotExist();
        assertThat(read.path("practices").path(0).has("practiceSlug")).isTrue();
        assertThat(read.path("practices").path(0).has("script")).isFalse();
    }

    @Test
    void shouldShowTheCallsTokensAndAttemptsOfAnOperationalReview() {
        var operational = data.operationalCheck(scenario, CheckOutcome.NOT_MET, Instant.now());
        spentOverTwoAttempts(operational);

        var read = detail(operational);

        var usage = read.path("usage");
        assertThat(new BigDecimal(read.path("cost").path("costUsd").asString())).isEqualByComparingTo("0.30");
        assertThat(usage.path("calls").asInt()).isEqualTo(3);
        assertThat(usage.path("inputTokens").asInt()).isEqualTo(300);
        assertThat(usage.path("outputTokens").asInt()).isEqualTo(30);
        assertThat(usage.path("attempts").size()).isEqualTo(2);
        assertThat(read.path("jobCount").asInt()).isOne();
    }

    private JsonNode detail(ReviewCheck check) {
        return Objects.requireNonNull(get("/practices/reviews/" + check.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    /** The review's run called a model once in its first attempt and twice in its second. */
    private void spentOverTwoAttempts(ReviewCheck check) {
        var run = data.scriptCall(check);
        for (int attempt = 0; attempt < 2; attempt++)
            jdbc.sql("""
                INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,
                    source_attempt,review_id,model_kind,total_calls,input_tokens,output_tokens,pricing_state,
                    funding_source,cost_usd,usage_provenance,measurement_verification,started_at,occurred_at)
                VALUES(gen_random_uuid(),:ws,'PRACTICE_REVIEW','REVIEW_JOB',:run,
                    :attempt,:review,'CHAT',:calls,:calls*100,:calls*10,'PRICED','INSTANCE',:calls*0.10,'PROXY',
                    'VERIFIED',now(),now())
                """)
                    .param("attempt", attempt)
                    .param("calls", attempt + 1)
                    .param("ws", check.getWorkspaceId())
                    .param("review", check.getReviewId())
                    .param("run", run)
                    .update();
    }

    @Test
    void foreignReviewIsNotFound() {
        var r = data.check(data.scenario(), CheckOutcome.MET, Instant.now());
        get("/practices/reviews/" + r.getReviewId()).expectStatus().isNotFound().expectBody(Void.class);
    }

    @Test
    void shouldNameTheRequesterInTheDetail() {
        var check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        long requester = Objects.requireNonNull(scenario.account().getId());
        jdbc.sql("UPDATE review SET requested_by_id=:requester WHERE id=:review")
                .param("requester", requester)
                .param("review", check.getReviewId())
                .update();

        get("/practices/reviews/" + check.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.requestedBy.displayName")
                .isEqualTo("S5 developer");
    }

    @ParameterizedTest
    @EnumSource(ReviewAudience.class)
    void shouldKeepTheWorkflowAndOnlyTheAllowedAnswerCountsAfterRuntimeExpiry(
            ReviewAudience audience, @Autowired TransactionTemplate transactions, @Autowired JdbcClient answers) {
        var at = Instant.now();
        var review = data.activeReview(
                scenario,
                scenarioAccountId,
                ReviewStatus.COMPLETE,
                at,
                scenarioAccountId,
                ReviewKind.ITEM,
                ReviewVersionKind.ITEM_REVISION,
                audience);
        transactions.executeWithoutResult(status -> BoardAnswerRows.store(
                answers,
                review.getWorkspaceId(),
                review.getId(),
                review.getItemId(),
                Objects.requireNonNull(review.getItemVersion()),
                "place",
                "A name is missing.",
                at));
        var page = get("/practices/reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].id")
                .isEqualTo(review.getId().toString())
                .jsonPath("$.content[0].origin")
                .isEqualTo("REQUEST")
                .jsonPath("$.content[0].practices")
                .isEmpty()
                .jsonPath("$.content[0].jobCount")
                .isEqualTo(0);
        if (audience == ReviewAudience.BOARD) {
            page.jsonPath("$.content[0].workflows").isEmpty();
        } else {
            page.jsonPath("$.content[0].workflows[0].key").isEqualTo(ReviewIntegrationData.WORKFLOW);
        }
        if (audience == ReviewAudience.OPERATIONAL) {
            page.jsonPath("$.content[0].checks.notMet")
                    .isEqualTo(1)
                    .jsonPath("$.content[0].checks.answered")
                    .isEqualTo(0);
        } else {
            page.jsonPath("$.content[0].checks").isEmpty();
        }
    }

    @Test
    void shouldOrderReviewsCreatedAtTheSameInstantByTheirStableIdentity() {
        var at = Instant.parse("2026-10-13T00:00:00Z");
        var first = data.check(scenario, CheckOutcome.MET, at);
        var second = data.check(scenario, CheckOutcome.NOT_MET, at);
        var ordered = List.of(
                        first.getReviewId().toString(), second.getReviewId().toString())
                .stream()
                .sorted(Comparator.reverseOrder())
                .toList();
        get("/practices/reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].id")
                .isEqualTo(ordered.getFirst())
                .jsonPath("$.content[1].id")
                .isEqualTo(ordered.getLast());
    }

    @Test
    void shouldListReviewsOldestFirstWhenSortIsOldest() {
        var older = data.check(scenario, CheckOutcome.MET, Instant.parse("2026-10-12T00:00:00Z"));
        var newer = data.check(scenario, CheckOutcome.NOT_MET, Instant.parse("2026-10-14T00:00:00Z"));
        get("/practices/reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].id")
                .isEqualTo(newer.getReviewId().toString());
        get("/practices/reviews?sort=OLDEST")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].id")
                .isEqualTo(older.getReviewId().toString())
                .jsonPath("$.content[1].id")
                .isEqualTo(newer.getReviewId().toString());
    }

    @Test
    void shouldCountThePracticesThatEarlierAttemptsEndedWhileAReviewWaitsToContinue() {
        var review = data.continuingReview(scenario, scenarioAccountId, 1, 3);
        data.waitingRun(review, Instant.now());

        get("/practices/reviews?queueState=WAITING")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].id")
                .isEqualTo(review.getId().toString())
                .jsonPath("$.content[0].status")
                .isEqualTo("QUEUED")
                .jsonPath("$.content[0].progress.practicesEnded")
                .isEqualTo(1)
                .jsonPath("$.content[0].progress.practicesTotal")
                .isEqualTo(3)
                .jsonPath("$.content[0].progress.continuing")
                .isEqualTo(true)
                .jsonPath("$.content[0].progress.stage")
                .isEqualTo("CONTINUING");
        get("/practices/reviews/" + review.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.progress.practicesEnded")
                .isEqualTo(1)
                .jsonPath("$.progress.continuing")
                .isEqualTo(true);
        get("/practices/reviews/queue")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.head[0].reviewId")
                .isEqualTo(review.getId().toString())
                .jsonPath("$.head[0].progress.practicesEnded")
                .isEqualTo(1)
                .jsonPath("$.head[0].progress.practicesTotal")
                .isEqualTo(3)
                .jsonPath("$.head[0].progress.continuing")
                .isEqualTo(true);
    }

    /** ADR 0125: the queue shows the waiting work, never whose work it is. */
    @Test
    void shouldNameNoDeveloperInTheQueue() {
        var review = data.queuedReviewOfOnePerson(scenario, scenarioAccountId);
        data.waitingRun(review, Instant.now());

        get("/practices/reviews/queue")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.head[0].reviewId")
                .isEqualTo(review.getId().toString())
                .jsonPath("$.head[0].person")
                .doesNotExist();
    }

    @Test
    void shouldWaitForItsFirstStartWhenOnlyAWithheldWorkflowEnded() {
        var review = data.continuingReview(scenario, scenarioAccountId, 0, 2);
        data.withheldAtCreation(scenario, review);
        data.waitingRun(review, Instant.now());

        get("/practices/reviews/queue")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.head[0].progress.practicesEnded")
                .isEqualTo(1)
                .jsonPath("$.head[0].progress.practicesTotal")
                .isEqualTo(3)
                .jsonPath("$.head[0].progress.continuing")
                .isEqualTo(false);
    }

    @Test
    void shouldReportAFinishedReviewAsReady() {
        var check = data.check(scenario, CheckOutcome.MET, Instant.parse("2026-10-20T00:00:00Z"));
        get("/practices/reviews/" + check.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.progress.stage")
                .isEqualTo("READY");
    }

    @Test
    void shouldNotReportAReviewThatCheckedEveryPracticeAsPartlyChecked() {
        // Settlement closes an admitted review as partial when no attempt confirmed its feedback composition.
        var check = data.check(
                scenario,
                CheckOutcome.MET,
                Instant.parse("2026-10-20T00:00:00Z"),
                ReviewStatus.PARTIAL,
                ReviewStopReason.COMPOSITION_UNCONFIRMED);

        get("/practices/reviews/" + check.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.progress.stage")
                .isEqualTo("READY");
    }

    @Test
    void shouldReportAnEndedReviewThatLeftAPracticeUncheckedAsPartlyChecked() {
        var check = data.check(
                scenario,
                CheckOutcome.MET,
                Instant.parse("2026-10-20T00:00:00Z"),
                ReviewStatus.PARTIAL,
                ReviewStopReason.READINESS_REFUSED);
        data.withheldAtCreation(scenario, check);

        get("/practices/reviews/" + check.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.progress.stage")
                .isEqualTo("PARTLY_CHECKED");
    }

    @Test
    void shouldReportChecksAsReadyOnlyOnceEachWorkflowEnded() {
        var staged = data.continuingReview(scenario, scenarioAccountId, 1, 2);
        var sealed = data.check(
                scenario, CheckOutcome.MET, Instant.parse("2026-10-20T00:00:00Z"), ReviewStatus.RUNNING, null);
        data.answered(sealed);

        get("/practices/reviews/" + staged.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.progress.stage")
                .isEqualTo("CONTINUING");
        get("/practices/reviews/" + sealed.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.progress.stage")
                .isEqualTo("CHECKS_READY");
    }

    @Test
    void shouldReportAnEndedReviewThatCheckedNothingAsWithheld() {
        var review = data.activeReview(
                scenario, scenarioAccountId, ReviewStatus.QUEUED, Instant.parse("2026-10-20T00:00:00Z"), null);
        jdbc.sql("UPDATE reviews.review_workflow SET state = 'WITHHELD', reason = 'READINESS_REFUSED'"
                        + " WHERE review_id = :id AND workspace_id = :ws")
                .param("id", review.getId())
                .param("ws", scenario.workspace().getId())
                .update();
        jdbc.sql("UPDATE review SET status = 'PARTIAL', stop_reason = 'READINESS_REFUSED', completed_at = now()"
                        + " WHERE id = :id AND workspace_id = :ws")
                .param("id", review.getId())
                .param("ws", scenario.workspace().getId())
                .update();

        get("/practices/reviews/" + review.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.progress.stage")
                .isEqualTo("WITHHELD")
                .jsonPath("$.progress.practicesTotal")
                .isEqualTo(1);
    }

    /** An admin reads the stored reason, also when a person's own setting stopped the review (ADR 0202 rule 1). */
    @ParameterizedTest
    @EnumSource(names = {"PERSONAL", "OPERATIONAL"})
    void shouldTellAnAdminThatAPersonsSettingStoppedTheReview(ReviewAudience audience) {
        var check = audience == ReviewAudience.PERSONAL
                ? data.check(scenario, CheckOutcome.MET, Instant.now())
                : data.operationalCheck(scenario, CheckOutcome.MET, Instant.now());
        var event = UUID.randomUUID();
        jdbc.sql(
                        "INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by) VALUES (:id,:ws,:item,'new_version','v1',now(),'WEBHOOK')")
                .param("id", event)
                .param("ws", check.getWorkspaceId())
                .param("item", check.getItemId())
                .update();

        var answers = staffAnswers(check, event, "ROLE_UNAVAILABLE", "CONSENT_WITHHELD");

        assertThat(answers).allSatisfy(answer -> assertThat(answer).contains("ROLE_UNAVAILABLE"));
        assertThat(answers.getLast()).contains("CONSENT_WITHHELD");
    }

    private List<String> staffAnswers(ReviewCheck check, UUID event, String practiceReason, String eventReason) {
        jdbc.sql("UPDATE review_practice SET status='WITHHELD', reason=:reason WHERE review_id=:review")
                .param("reason", practiceReason)
                .param("review", check.getReviewId())
                .update();
        OccasionHistory.decide(event, "WITHHELD", eventReason, null);
        return Stream.of(
                        "/practices/reviews",
                        "/practices/reviews/" + check.getReviewId(),
                        "/evaluation/traces/items/" + check.getItemId())
                .map(path -> Objects.requireNonNull(get(path)
                        .expectStatus()
                        .isOk()
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody()))
                .toList();
    }

    @Test
    void shouldListOnlyReviewsWhoseRunIsInTheQueueStateAsTheQueueCountsIt() {
        var at = Instant.parse("2026-10-20T00:00:00Z");
        var waiting = data.check(scenario, CheckOutcome.MET, at);
        data.run(waiting.getWorkspaceId(), waiting.getReviewId(), at, null, null);
        var running = data.check(scenario, CheckOutcome.MET, at.plusSeconds(120));
        data.run(running.getWorkspaceId(), running.getReviewId(), at, at, null);
        var finished = data.check(scenario, CheckOutcome.MET, at.plusSeconds(180));
        data.run(finished.getWorkspaceId(), finished.getReviewId(), at, at, at);
        get("/practices/reviews/queue")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.waiting")
                .isEqualTo(1)
                .jsonPath("$.running")
                .isEqualTo(1);
        for (var expected : List.of(
                List.of("WAITING", waiting.getReviewId().toString()),
                List.of("RUNNING", running.getReviewId().toString()))) {
            get("/practices/reviews?queueState=" + expected.getFirst())
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.totalElements")
                    .isEqualTo(1)
                    .jsonPath("$.content[0].id")
                    .isEqualTo(expected.getLast());
        }
    }

    @ParameterizedTest
    @EnumSource(ReviewStatus.class)
    void shouldExposeEachPersistedStateInReviewDetailListAndCounts(ReviewStatus status) {
        var check = data.check(scenario, CheckOutcome.MET, Instant.now(), status);
        if (!status.isTerminal())
            data.run(
                    check.getWorkspaceId(),
                    check.getReviewId(),
                    check.getRecordedAt(),
                    status == ReviewStatus.RUNNING ? check.getRecordedAt() : null,
                    null);

        get("/practices/reviews/" + check.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo(status.name());
        get("/practices/reviews?status=" + status)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1)
                .jsonPath("$.content[0].id")
                .isEqualTo(check.getReviewId().toString())
                .jsonPath("$.content[0].status")
                .isEqualTo(status.name());
        get("/practices/reviews/overview?allTime=true")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.reviews.queued")
                .isEqualTo(status == ReviewStatus.QUEUED ? 1 : 0)
                .jsonPath("$.reviews.running")
                .isEqualTo(status == ReviewStatus.RUNNING ? 1 : 0)
                .jsonPath("$.reviews.complete")
                .isEmpty()
                .jsonPath("$.buckets[0].reviews")
                .isEmpty();
    }

    @Test
    void shouldFindAReviewByItsPracticeWhetherOrNotAPersonalCheckIsMarkedIncorrect() {
        var check = data.check(scenario, CheckOutcome.MET, Instant.now());
        data.mark(check, CheckMarkKind.INCORRECT, scenarioAccountId);
        get("/practices/reviews?practiceSlug=" + scenario.practice().key())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1)
                .jsonPath("$.content[0].id")
                .isEqualTo(check.getReviewId().toString());
    }

    @Test
    void listIsScopedToWorkspace() {
        data.check(scenario, CheckOutcome.MET, Instant.now());
        data.check(data.scenario(), CheckOutcome.NOT_MET, Instant.now());
        get("/practices/reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1);
    }
}
