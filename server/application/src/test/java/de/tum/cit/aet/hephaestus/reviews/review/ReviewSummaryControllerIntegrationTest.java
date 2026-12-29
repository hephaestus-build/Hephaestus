package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewChangeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewDifference;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.scan.ScanReportTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.trace.ItemTraceQueryService;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.IntConsumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class ReviewSummaryControllerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    @Autowired
    SqlReadMeasurement reads;

    @Autowired
    ReviewSummaryQueryService summaries;

    @Autowired
    ItemTraceQueryService traces;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    ReviewPracticeRepository assignments;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ScanReportTestData scans;

    @Autowired
    PracticeModelTestFixtures fixtures;

    @Autowired
    ItemRepository items;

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
    void shouldReadAPageOfReviewsAndTheirWorksTraceInAFixedNumberOfStatementsWhateverTheirPracticesAndRuns() {
        // The scan scenario's practice also scans files, so the page can hold a scan beside the reviews of the work.
        var scanned = scans.scenario();
        scenario = scanned.owner();
        scenarioAccountId = Objects.requireNonNull(scenario.account().getId());
        var alongside = List.of(practice(), practice());
        List<Result> recorded = new ArrayList<>();
        Map<UUID, UUID> eventOfReview = new HashMap<>();
        IntConsumer reviews = count -> {
            for (int review = 0; review < count; review++) {
                var at = Instant.now();
                // Each new review of the work replaces the claim the previous one held, as the store does.
                if (!recorded.isEmpty()) data.end(recorded.getLast(), at);
                var result = data.operationalResult(
                        scenario, recorded.size() % 2 == 0 ? ResultOutcome.MET : ResultOutcome.NOT_MET, at);
                // The first reviews pin one practice alongside, the later ones two.
                pinAlongside(result, recorded.size() < 2 ? alongside.subList(0, 1) : alongside);
                scriptCall(result);
                // Every other review starts from an event of the work; the others keep their requester.
                if (recorded.size() % 2 == 0) eventOfReview.put(result.getReviewId(), startedByEvent(result));
                fixtures.feedback(result, FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, "Recorded feedback");
                recorded.add(result);
            }
        };
        long ws = scenario.workspace().getId();
        long itemId = Objects.requireNonNull(scenario.item().getId());
        var everything = new ReviewFilterParams(null, null, null, null, null, null, null, null, null, null);

        var scan = scans.scan(scanned, ReviewStatus.COMPLETE, Instant.now());
        scans.result(scanned, scan);
        reviews.accept(2);
        var fewList = reads.measure(() -> summaries.list(ws, everything, PageRequest.of(0, 100)));
        var fewTrace = reads.measure(() -> traces.trace(ws, itemId));
        reviews.accept(8);
        var onOtherFile = otherFile(scanned);
        var laterScan = scans.scan(onOtherFile, ReviewStatus.COMPLETE, Instant.now());
        scans.result(onOtherFile, laterScan);
        var manyList = reads.measure(() -> summaries.list(ws, everything, PageRequest.of(0, 100)));
        var manyTrace = reads.measure(() -> traces.trace(ws, itemId));

        assertThat(fewList.value().getContent()).hasSize(3);
        assertThat(manyList.value().getContent()).hasSize(12);
        for (var eachScan : List.of(scan, laterScan)) {
            var scanSummary = manyList.value().getContent().stream()
                    .filter(s -> s.id().equals(eachScan.getId()))
                    .findFirst()
                    .orElseThrow();
            assertThat(Objects.requireNonNull(scanSummary.results()).notMet()).isOne();
            assertThat(scanSummary.jobCount()).isOne();
        }
        for (int review = 0; review < recorded.size(); review++) {
            var result = recorded.get(review);
            var summary = manyList.value().getContent().stream()
                    .filter(s -> s.id().equals(result.getReviewId()))
                    .findFirst()
                    .orElseThrow();
            boolean met = result.getOutcome() == ResultOutcome.MET;
            assertThat(summary.practices()).hasSize(review < 2 ? 2 : 3);
            var outcomes = Objects.requireNonNull(summary.results());
            assertThat(outcomes.met()).isEqualTo(met ? 1 : 0);
            assertThat(outcomes.notMet()).isEqualTo(met ? 0 : 1);
            assertThat(summary.jobCount()).isEqualTo(1);
            assertThat(summary.feedback().delivered()).isOne();
            var event = eventOfReview.get(result.getReviewId());
            if (event == null) {
                assertThat(summary.startedBy()).isNull();
            } else {
                assertThat(Objects.requireNonNull(summary.startedBy()).id()).isEqualTo(event);
            }
            var reviewed = summary.practices().stream()
                    .filter(practice ->
                            practice.practiceSlug().equals(scenario.practice().getSlug()))
                    .findFirst()
                    .orElseThrow();
            assertThat(reviewed.itemCounts().listed()).isOne();
            assertThat(reviewed.itemCounts().reviewed()).isOne();
        }
        assertThat(manyTrace.value().reviews()).hasSize(10);
        assertThat(manyList.cost().statements()).isEqualTo(fewList.cost().statements());
        assertThat(manyTrace.cost().statements()).isEqualTo(fewTrace.cost().statements());
    }

    @Test
    void shouldKeepTheSetupAfterAGuidanceEditWhenTheEarlierScanIsOnAnotherPage(@Autowired JsonMapper json) {
        var scanned = scans.scenario();
        var ws = scanned.owner().workspace().getId();
        var earlier = scans.scan(scanned, ReviewStatus.COMPLETE, Instant.now().minusSeconds(120));
        var before = scans.result(scanned, earlier);
        // The baseline froze before the upgrade changed the digest of each stored version.
        jdbc.sql("""
                UPDATE review SET report = jsonb_set(report, '{practices,0,reviewDigest}', '"v6:old"')
                WHERE workspace_id = :ws AND id = :id
                """).param("ws", ws).param("id", earlier.getId()).update();

        var practice = scanned.owner().practice();
        var edited = practice.getCurrentVersion().getDefinition();
        ((ObjectNode) edited.path("guidance")).put("goingWell", "You name the issue.");
        versions.append(practice, json.treeToValue(edited, PracticeDefinition.class), null);
        var later = scans.scan(scanned, ReviewStatus.COMPLETE, Instant.now().minusSeconds(60));
        var after = scans.result(scanned, later);
        assertThat(after.getPracticeVersionId()).isNotEqualTo(before.getPracticeVersionId());

        var everything = new ReviewFilterParams(null, null, null, null, null, null, null, null, null, null);
        var page = summaries.list(ws, everything, PageRequest.of(0, 1));
        assertThat(jdbc.sql("""
                        SELECT report #>> '{practices,0,reviewDigest}' FROM review
                        WHERE workspace_id = :ws AND id = :id
                        """)
                        .param("ws", ws)
                        .param("id", earlier.getId())
                        .query(String.class)
                        .single())
                .isEqualTo("v6:old");
        assertThat(page.getContent()).singleElement().satisfies(summary -> {
            assertThat(summary.id()).isEqualTo(later.getId());
            assertThat(summary.change())
                    .isEqualTo(new ReviewChangeDTO(earlier.getId(), ReviewDifference.SAME, ReviewDifference.SAME));
        });
    }

    private Practice practice() {
        return versions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                "pinned-alongside-" + UUID.randomUUID().toString().substring(0, 8),
                scenario.item().getKind(),
                DefinitionTestFixtures.definition(),
                null,
                0,
                scenarioAccountId));
    }

    /** The review also pins {@code practices}, as a review of several practices on one work does. */
    private void pinAlongside(Result result, List<Practice> practices) {
        var first = assignments
                .findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(result.getWorkspaceId(), result.getReviewId())
                .getFirst();
        practices.forEach(practice -> assignments.saveAndFlush(ReviewPractice.builder()
                .workspaceId(result.getWorkspaceId())
                .reviewId(result.getReviewId())
                .practiceId(Objects.requireNonNull(practice.getId()))
                .practiceVersionId(practice.getCurrentVersion().getId())
                .level(first.getLevel())
                .status(first.getStatus())
                .itemsListed(1)
                .listingComplete(true)
                .captureDecision(first.getCaptureDecision())
                .method(first.getMethod())
                .build()));
    }

    /** The scan scenario on another file of its repository, so a second scan holds a member of its own. */
    private ScanReportTestData.Scenario otherFile(ScanReportTestData.Scenario scanned) {
        var file = new Item();
        file.setWorkspaceId(scanned.repository().getWorkspaceId());
        file.setKind(new ItemKind("scm.file"));
        file.setParentId(scanned.repository().getId());
        file.setPath("src/Other.java");
        file.setCreatedAt(Instant.now().minusSeconds(7200));
        items.saveAndFlush(file);
        return new ScanReportTestData.Scenario(scanned.owner(), scanned.repository(), file);
    }

    /** The result's review starts from an opened event of its work instead of a request. */
    private UUID startedByEvent(Result result) {
        var event = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by)
            VALUES(:id,:ws,:item,'scm.pull_request.opened',:version,:at,'WEBHOOK')
            """)
                .param("id", event)
                .param("ws", result.getWorkspaceId())
                .param("item", result.getItemId())
                .param("version", result.getItemVersion())
                .param("at", Timestamp.from(result.getRecordedAt()))
                .update();
        OccasionHistory.decide(event, "STARTED", null, null);
        jdbc.sql("UPDATE review SET origin='EVENT',requested_by_id=NULL,event_id=:event WHERE id=:review")
                .param("event", event)
                .param("review", result.getReviewId())
                .update();
        return event;
    }

    /** A finished job of the result's review whose practice script called one model. */
    private UUID scriptCall(Result result) {
        var job = data.job(result);
        jdbc.sql("""
            INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,source_attempt,model_kind,
                practice_id,total_calls,pricing_state,usage_provenance,measurement_verification,started_at,occurred_at)
            VALUES(gen_random_uuid(),:ws,'PRACTICE_REVIEW','PRACTICE_SCRIPT_DECISION',:job,1,'DECISION',:practice,1,
                'UNPRICED','PROXY','VERIFIED',now(),now())
            """)
                .param("job", job)
                .param("practice", result.getPracticeId())
                .param("ws", result.getWorkspaceId())
                .update();
        return job;
    }

    @Test
    void summaryUsesDurableReviewIdentity() {
        var r = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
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
        var r = data.operationalResult(scenario, ResultOutcome.MET, Instant.now());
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
        var personal = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        spentOverTwoAttempts(personal);
        jdbc.sql("UPDATE review_practice SET status='WITHHELD',reason='EXECUTION_FAILED' WHERE review_id=:review")
                .param("review", personal.getReviewId())
                .update();

        var read = detail(personal);

        assertThat(new BigDecimal(read.path("cost").path("costUsd").asString())).isEqualByComparingTo("0.30");
        assertThat(read.path("cost").path("priced").asBoolean()).isTrue();
        assertThat(read.get("usage").isNull()).isTrue();
        assertThat(read.get("runtime").isNull()).isTrue();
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
        var operational = data.operationalResult(scenario, ResultOutcome.NOT_MET, Instant.now());
        spentOverTwoAttempts(operational);

        var read = detail(operational);

        var usage = read.path("usage");
        assertThat(new BigDecimal(read.path("cost").path("costUsd").asString())).isEqualByComparingTo("0.30");
        assertThat(usage.path("calls").asInt()).isEqualTo(3);
        assertThat(usage.path("inputTokens").asInt()).isEqualTo(300);
        assertThat(usage.path("outputTokens").asInt()).isEqualTo(30);
        assertThat(usage.path("attempts").size()).isEqualTo(2);
        assertThat(read.path("runtime").path("jobs").size()).isOne();
    }

    private JsonNode detail(Result result) {
        return Objects.requireNonNull(get("/practices/reviews/" + result.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    /** The review's job called a model once in its first attempt and twice in its second. */
    private void spentOverTwoAttempts(Result result) {
        var job = scriptCall(result);
        for (int attempt = 0; attempt < 2; attempt++)
            jdbc.sql("""
                INSERT INTO llm_usage_event(id,workspace_id,run_id,lease_epoch,call_state,job_type,source_type,source_id,
                    source_attempt,review_id,model_kind,total_calls,input_tokens,output_tokens,pricing_state,
                    funding_source,cost_usd,usage_provenance,measurement_verification,started_at,occurred_at)
                SELECT gen_random_uuid(),j.workspace_id,j.run_id,r.lease_epoch,'ENDED','PRACTICE_REVIEW','REVIEW_JOB',j.id,
                    :attempt,j.review_id,'CHAT',:calls,:calls*100,:calls*10,'PRICED','INSTANCE',:calls*0.10,'PROXY',
                    'VERIFIED',now(),now()
                FROM review_job j JOIN agent_run r ON r.id=j.run_id WHERE j.id=:job
                """)
                    .param("attempt", attempt)
                    .param("calls", attempt + 1)
                    .param("job", job)
                    .update();
    }

    @Test
    void foreignReviewIsNotFound() {
        var r = data.result(data.scenario(), ResultOutcome.MET, Instant.now());
        get("/practices/reviews/" + r.getReviewId()).expectStatus().isNotFound().expectBody(Void.class);
    }

    @Test
    void shouldNameTheRequesterInTheDetail() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        long requester = Objects.requireNonNull(scenario.account().getId());
        jdbc.sql("UPDATE review SET requested_by_id=:requester WHERE id=:review")
                .param("requester", requester)
                .param("review", result.getReviewId())
                .update();

        get("/practices/reviews/" + result.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.requestedBy.displayName")
                .isEqualTo("S5 developer");
    }

    @Test
    void shouldRetainPinnedPracticeAndDeveloperFactsAfterRuntimeExpiry() {
        var result = data.operationalResult(scenario, ResultOutcome.NOT_MET, Instant.now());
        get("/practices/reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].id")
                .isEqualTo(result.getReviewId().toString())
                .jsonPath("$.content[0].origin")
                .isEqualTo("REQUEST")
                .jsonPath("$.content[0].practices[0].practiceVersionId")
                .isEqualTo(Long.toString(Objects.requireNonNull(
                        scenario.practice().getCurrentVersion().getId())))
                .jsonPath("$.content[0].practices[0].results.notMet")
                .isEqualTo(1)
                .jsonPath("$.content[0].jobCount")
                .isEqualTo(0);
    }

    @Test
    void shouldOrderReviewsCreatedAtTheSameInstantByTheirStableIdentity() {
        var at = Instant.parse("2026-10-13T00:00:00Z");
        var first = data.result(scenario, ResultOutcome.MET, at);
        data.end(first, at);
        var second = data.result(scenario, ResultOutcome.NOT_MET, at);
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
        var older = data.result(scenario, ResultOutcome.MET, Instant.parse("2026-10-12T00:00:00Z"));
        data.end(older, Instant.parse("2026-10-13T00:00:00Z"));
        var newer = data.result(scenario, ResultOutcome.NOT_MET, Instant.parse("2026-10-14T00:00:00Z"));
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
    void shouldNotCountAPracticeWithheldBeforeTheFirstAttemptAsFinished() {
        var review = data.continuingReview(scenario, scenarioAccountId, 0, 2);
        data.withheldAtCreation(scenario, review);

        get("/practices/reviews/queue")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.head[0].progress.practicesEnded")
                .isEqualTo(0)
                .jsonPath("$.head[0].progress.practicesTotal")
                .isEqualTo(2)
                .jsonPath("$.head[0].progress.continuing")
                .isEqualTo(false);
    }

    @Test
    void shouldReportAFinishedReviewAsReady() {
        var result = data.result(scenario, ResultOutcome.MET, Instant.parse("2026-10-20T00:00:00Z"));
        get("/practices/reviews/" + result.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.progress.stage")
                .isEqualTo("READY");
    }

    @Test
    void shouldNotReportAReviewThatCheckedEveryPracticeAsPartlyChecked() {
        // Settlement closes an admitted review as partial when no attempt confirmed its feedback composition.
        var result = data.result(
                scenario,
                ResultOutcome.MET,
                Instant.parse("2026-10-20T00:00:00Z"),
                ReviewStatus.PARTIAL,
                ReviewStopReason.COMPOSITION_UNCONFIRMED);

        get("/practices/reviews/" + result.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.progress.stage")
                .isEqualTo("READY");
    }

    @Test
    void shouldReportAnEndedReviewThatLeftAPracticeUncheckedAsPartlyChecked() {
        var result = data.result(
                scenario,
                ResultOutcome.MET,
                Instant.parse("2026-10-20T00:00:00Z"),
                ReviewStatus.PARTIAL,
                ReviewStopReason.READINESS_REFUSED);
        data.withheldAtCreation(scenario, result);

        get("/practices/reviews/" + result.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.progress.stage")
                .isEqualTo("PARTLY_CHECKED");
    }

    @Test
    void shouldReportObservationsAsReadyOnlyOnceTheyAreSealed() {
        // Every practice ended, but the attempt keeps what it staged private until the seal.
        var staged = data.continuingReview(scenario, scenarioAccountId, 2, 2);
        var sealed = data.result(
                scenario, ResultOutcome.MET, Instant.parse("2026-10-20T00:00:00Z"), ReviewStatus.RUNNING, null);

        get("/practices/reviews/" + staged.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.progress.stage")
                .isEqualTo("CHECKING");
        get("/practices/reviews/" + sealed.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.progress.stage")
                .isEqualTo("OBSERVATIONS_READY");
    }

    @Test
    void shouldReportAnEndedReviewThatCheckedNothingAsWithheld() {
        var review = data.activeReview(
                scenario, scenarioAccountId, ReviewStatus.QUEUED, Instant.parse("2026-10-20T00:00:00Z"), null);
        jdbc.sql("UPDATE review_item SET state = 'WITHHELD', reason = 'READINESS_REFUSED'"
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
                .isEqualTo(0);
    }

    /**
     * ADR 0125 decision 1: what a person set for themselves is private. The same review, with only its stored reasons
     * changed from a person's setting to another cause, gives staff the same bytes on every route.
     */
    @ParameterizedTest
    @EnumSource(names = {"PERSONAL", "OPERATIONAL"})
    void shouldGiveStaffTheSameAnswersWhetherOrNotAPersonsSettingStoppedTheReview(ReviewAudience audience) {
        boolean personal = audience == ReviewAudience.PERSONAL;
        var result = personal
                ? data.result(scenario, ResultOutcome.MET, Instant.now())
                : data.operationalResult(scenario, ResultOutcome.MET, Instant.now());
        var job = data.job(result);
        jdbc.sql("UPDATE review_job SET status='CANCELLED', run_id=:run, attempt=1 WHERE id=:id")
                .param(
                        "run",
                        RuntimeJobTestData.insertRun(
                                jdbc, result.getWorkspaceId(), result.getReviewId(), "CANCELLED", 1))
                .param("id", job)
                .update();
        var event = UUID.randomUUID();
        jdbc.sql(
                        "INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by) VALUES (:id,:ws,:item,'scm.pull_request.updated','v1',now(),'WEBHOOK')")
                .param("id", event)
                .param("ws", result.getWorkspaceId())
                .param("item", result.getItemId())
                .update();

        var byAnotherCause = staffAnswers(
                result, job, event, "ROLE_UNAVAILABLE", "NO_ACTIVE_PRACTICE", "MODEL_UNAVAILABLE", "The model is off.");
        var byASetting = staffAnswers(
                result,
                job,
                event,
                "CONSENT_WITHHELD",
                "MEMBER_AI_DECLINED",
                "MEMBER_AI_DECLINED",
                "The AI choice of a person of this review does not allow it.");

        assertThat(byASetting).isEqualTo(byAnotherCause);
        String answers = String.join("\n", byASetting);
        assertThat(answers).contains("ROLE_UNAVAILABLE", "NO_ACTIVE_PRACTICE");
        assertThat(answers.contains("No review model was available for this work."))
                .as("only the jobs say it, and a personal review shows none")
                .isEqualTo(!personal);
    }

    private List<String> staffAnswers(
            Result result,
            UUID job,
            UUID event,
            String practiceReason,
            String eventReason,
            String jobReason,
            String jobMessage) {
        jdbc.sql("UPDATE review_practice SET status='WITHHELD', reason=:reason WHERE review_id=:review")
                .param("reason", practiceReason)
                .param("review", result.getReviewId())
                .update();
        OccasionHistory.decide(event, "WITHHELD", eventReason, null);
        jdbc.sql("UPDATE review_job SET status='CANCELLED', cancellation_reason=:reason, error_message=:message"
                        + " WHERE id=:id")
                .param("reason", jobReason)
                .param("message", jobMessage)
                .param("id", job)
                .update();
        return Stream.of(
                        "/practices/reviews",
                        "/practices/reviews/" + result.getReviewId(),
                        "/practices/reviews/" + result.getReviewId() + "/coverage",
                        "/practices/items/" + result.getItemId() + "/trace")
                .map(path -> Objects.requireNonNull(get(path)
                        .expectStatus()
                        .isOk()
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody()))
                .toList();
    }

    @Test
    void shouldListOnlyReviewsWhoseJobIsInTheQueueStateAsTheQueueCountsIt() {
        var at = Instant.parse("2026-10-20T00:00:00Z");
        // One current result per practice, item and developer: each review's result ends before the next.
        var waiting = data.result(scenario, ResultOutcome.MET, at);
        data.activeJob(waiting, "QUEUED", null);
        data.end(waiting, at.plusSeconds(30));
        var held = data.result(scenario, ResultOutcome.MET, at.plusSeconds(60));
        data.activeJob(held, "QUEUED", AgentRunHold.BUDGET);
        data.end(held, at.plusSeconds(90));
        var running = data.result(scenario, ResultOutcome.MET, at.plusSeconds(120));
        data.activeJob(running, "RUNNING", null);
        data.end(running, at.plusSeconds(150));
        var finished = data.result(scenario, ResultOutcome.MET, at.plusSeconds(180));
        data.job(finished);
        get("/practices/reviews/queue")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.waiting")
                .isEqualTo(1)
                .jsonPath("$.heldForBudget")
                .isEqualTo(1)
                .jsonPath("$.running")
                .isEqualTo(1);
        for (var expected : List.of(
                List.of("WAITING", waiting.getReviewId().toString()),
                List.of("HELD", held.getReviewId().toString()),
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
        var result = data.result(scenario, ResultOutcome.MET, Instant.now(), status);
        if (!status.isTerminal()) data.activeJob(result, status.name(), null);

        get("/practices/reviews/" + result.getReviewId())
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
                .isEqualTo(result.getReviewId().toString())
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
    void shouldFindAReviewByItsPracticeWhetherOrNotAPersonalObservationIsMarkedIncorrect() {
        var result = data.result(scenario, ResultOutcome.MET, Instant.now());
        data.mark(result, ResultMarkKind.INCORRECT, scenarioAccountId);
        get("/practices/reviews?practiceSlug=" + scenario.practice().getSlug())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1)
                .jsonPath("$.content[0].id")
                .isEqualTo(result.getReviewId().toString());
    }

    @Test
    void listIsScopedToWorkspace() {
        data.result(scenario, ResultOutcome.MET, Instant.now());
        data.result(data.scenario(), ResultOutcome.NOT_MET, Instant.now());
        get("/practices/reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1);
    }
}
