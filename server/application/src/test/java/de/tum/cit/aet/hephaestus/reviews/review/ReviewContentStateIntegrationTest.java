package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The admin review routes show a board review as run metadata only, to every reader, an administrator too (ADR 0167
 * decision 3). Its practices, results, error texts and the name of the board stay with the editor host.
 * Each case keeps a person's review as its control.
 */
class ReviewContentStateIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private WebTestClient http;

    @Autowired
    private ResultRepository results;

    @Autowired
    private ProblemRepository problems;

    private Scenario scm;
    private BoardReviewRows rows;
    private long ws;
    private long developer;
    private Instant at;
    private Instant overviewFrom;
    private Result shown;
    private Result ofBoard;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scm = data.scenario();
        ws = scm.workspace().getId();
        developer = Objects.requireNonNull(scm.account().getId());
        rows = new BoardReviewRows(jdbc);
        // Keep both reviews on the same UTC day.
        at = Instant.now().truncatedTo(ChronoUnit.DAYS).minus(12, ChronoUnit.HOURS);
        shown = data.operationalResult(scm, ResultOutcome.NOT_MET, at);
        ofBoard = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, at.minusSeconds(60), at.plusSeconds(60));
        // A hidden review counts at the start of its UTC day (ADR 0125 decision 14).
        overviewFrom = at.truncatedTo(ChronoUnit.DAYS);
        rows.asBoardReview(ofBoard.getReviewId());
    }

    @Test
    void shouldListABoardReviewAsMetadataAndNotFindItByThePracticeOfItsResults() {
        var page = body("/practices/reviews?size=100");
        var hidden = row(page, ofBoard.getReviewId());
        assertHidden(hidden);
        assertThat(hidden.get("coverage"))
                .as("a hidden review keeps its coverage")
                .isNotEmpty();
        assertShown(row(page, shown.getReviewId()));

        var byPractice = body(
                "/practices/reviews?size=100&practiceSlug=" + scm.practice().getSlug());
        assertThat(ids(byPractice))
                .contains(shown.getReviewId().toString())
                .doesNotContain(ofBoard.getReviewId().toString());
    }

    /** A job's error can quote the board. The shared detail keeps the job's metadata and conceals the error. */
    @Test
    void shouldShowABoardReviewsRunMetadataWithoutItsErrorTexts() {
        for (var review : new Result[] {ofBoard, shown})
            jdbc.sql("UPDATE review_job SET error_message = 'quoted from the work' WHERE id = :id")
                    .param("id", data.job(review))
                    .update();
        var detail = body("/practices/reviews/" + ofBoard.getReviewId());

        assertHidden(detail);
        assertThat(detail.path("usage").isObject()).isTrue();
        var job = detail.path("runtime").path("jobs").get(0);
        assertThat(job.path("status").asString()).isEqualTo("COMPLETED");
        assertThat(job.path("errorMessage").isNull()).isTrue();
        assertThat(detail.toString()).doesNotContain("quoted from the work");
        assertThat(body("/practices/reviews/" + shown.getReviewId())
                        .path("runtime")
                        .path("jobs")
                        .get(0)
                        .path("errorMessage")
                        .asString())
                .isEqualTo("quoted from the work");
        get("/practices/reviews/"
                        + data.result(data.inAnotherWorkspace(scm), ResultOutcome.MET, at)
                                .getReviewId())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldNameThePersonWhoAskedForABoardReview() {
        var review = data.activeReview(scm, developer, ReviewStatus.QUEUED, Instant.now(), developer);
        rows.asBoardReview(review.getId());

        var detail = body("/practices/reviews/" + review.getId());

        assertHidden(detail);
        assertThat(detail.path("requestedBy").path("id").asString()).isEqualTo(String.valueOf(developer));
    }

    @Test
    void shouldLetAnAdministratorCancelABoardReview() {
        var hidden = data.activeReview(scm, developer, ReviewStatus.QUEUED, Instant.now(), developer);
        rows.asBoardReview(hidden.getId());

        cancel(hidden.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.id")
                .isEqualTo(hidden.getId().toString())
                .jsonPath("$.status")
                .isEqualTo("CANCELLED")
                .jsonPath("$.contentState")
                .isEqualTo("HIDDEN");
        cancel(UUID.randomUUID()).expectStatus().isNotFound().expectBody(Void.class);
    }

    /** A hidden review's job takes no place in the queue's head (ADR 0125 decision 14). */
    @Test
    void shouldKeepABoardJobOutOfTheQueueHead() {
        var queued = data.queuedReviewOfOnePerson(data.onOtherWork(scm), developer);
        rows.asBoardReview(queued.getId());
        var twin = data.queuedReviewOfOnePerson(data.onOtherWork(scm, new ItemKind("chat.thread"), 10L), developer);

        assertThat(reviewsOf(body("/practices/reviews/queue").get("head")))
                .contains(twin.getId().toString())
                .doesNotContain(queued.getId().toString());
    }

    @Test
    void shouldOmitBoardRunDurationsFromDailyTotals() {
        data.job(ofBoard, at);
        var day = body("/overview/mentoring?allTime=true").path("days").get(0);
        assertThat(day.path("amount").asLong()).isOne();
        for (String field : List.of("waiting", "elapsed", "completionSeconds")) {
            assertThat(day.hasNonNull(field)).as(field).isFalse();
        }
    }

    @Test
    void shouldCountBoardRunsInTheOverviewButNotWhatTheyFound() {
        // Five reviews of each audience, so that each figure is shown.
        var boardResults = new ArrayList<>(List.of(ofBoard));
        for (int i = 0; i < 4; i++) {
            shownResult();
            var another = shownResult();
            rows.asBoardReview(another.getReviewId());
            boardResults.add(another);
        }
        boardResults.forEach(result -> data.mark(result, ResultMarkKind.INCORRECT, developer));

        var overview = body("/practices/reviews/overview?from=" + overviewFrom + "&to=" + at.plusSeconds(120));

        assertThat(overview.path("reviews").path("complete").asInt()).isEqualTo(10);
        assertThat(overview.path("results").path("notMet").asInt()).isEqualTo(5);
        assertThat(overview.path("resultsMarkedIncorrect").asInt()).isZero();
    }

    /** A board review's stage times are exact, so no figure holds them (ADR 0125 decision 14). */
    @Test
    void shouldLeaveBoardReviewsOutOfTheTimingFigures() {
        var timed = new ArrayList<>(List.of(shown, ofBoard));
        for (int i = 0; i < 4; i++) {
            timed.add(shownResult());
        }
        for (var result : timed) {
            JdbcClient.create(PostgreSQLTestContainer.ownerJdbc())
                    .sql("INSERT INTO composition_record (id, workspace_id, review_id, public_review_at)"
                            + " SELECT gen_random_uuid(), workspace_id, id, completed_at FROM review WHERE id = :id")
                    .param("id", result.getReviewId())
                    .update();
        }

        var timing = body("/practices/reviews/timing?from=" + at.minusSeconds(120) + "&to=" + at.plusSeconds(120));

        assertThat(timing.path("finished").path("count").asInt()).isEqualTo(5);
    }

    @Test
    void shouldAnswerABoardReviewsResultsAsUnknownAndLeaveThemOutOfTheLists() {
        var problem = problems.findByWorkspaceIdAndResultIdOrderByPositionAsc(ws, ofBoard.getId())
                .getFirst();
        for (var path : List.of(
                "/practices/reviews/results/" + ofBoard.getId(),
                "/practices/reviews/results/" + ofBoard.getId() + "/marks",
                "/practices/reviews/problems/" + problem.getId()))
            get(path).expectStatus().isNotFound().expectBody(Void.class);
        get("/practices/reviews/results/" + shown.getId()).expectStatus().isOk().expectBody(Void.class);

        assertThat(ids(body("/practices/reviews/results?size=100")))
                .contains(shown.getId().toString())
                .doesNotContain(ofBoard.getId().toString());
        assertThat(body("/practices/reviews/problems?openOnly=false&reviewId=" + ofBoard.getReviewId())
                        .get("totalElements")
                        .asLong())
                .isZero();
        var counts = body("/practices/reviews/tab-counts");
        assertThat(counts.get("reviews").asLong()).isEqualTo(2);
        assertThat(counts.get("results").asLong()).isEqualTo(1);
    }

    @Test
    void shouldLeaveABoardResultOutOfPracticeStandingsAndPlacesOnWork() {
        assertThat(results.forDevelopersSince(ws, List.of(developer), Instant.EPOCH, false))
                .extracting(result -> result.id())
                .contains(shown.getId())
                .doesNotContain(ofBoard.getId());
        assertThat(results.placesOnWork(ws, developer, List.of(shown.getReviewId(), ofBoard.getReviewId())))
                .containsOnlyKeys(shown.getReviewId());
    }

    /** The admin routes answer a member who is not staff as forbidden: they are for admins only. */
    @Test
    void shouldRefuseAMemberWhoIsNotStaffOnEveryRoute() {
        var member = data.member(ws);
        String token = "mock-jwt-member-" + member.getId();
        for (var path : new String[] {
            "/practices/reviews?size=100", "/practices/reviews/" + ofBoard.getReviewId(), "/practices/reviews/queue"
        })
            http.get()
                    .uri(root() + path)
                    .headers(h -> h.setBearerAuth(token))
                    .exchange()
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
        http.post()
                .uri(root() + "/practices/reviews/" + ofBoard.getReviewId() + "/cancel")
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    /** The result of another operational review, on other work, that every reader of the workspace reads. */
    private Result shownResult() {
        return data.operationalResult(data.onOtherWork(scm), ResultOutcome.NOT_MET, at);
    }

    private static void assertShown(JsonNode review) {
        assertThat(review.get("contentState").asString()).isEqualTo("SHOWN");
        assertThat(review.get("practices")).isNotEmpty();
        assertThat(review.get("results").isNull()).isFalse();
        assertThat(review.get("item").get("label").asString()).isNotEqualTo(ReviewContentStates.CAPTURED_LABEL);
    }

    private static void assertHidden(JsonNode review) {
        assertThat(review.get("contentState").asString()).isEqualTo("HIDDEN");
        assertThat(review.get("practices")).isEmpty();
        assertThat(review.get("results").isNull()).isTrue();
        assertThat(review.get("itemVersion").isNull()).isTrue();
        assertThat(review.get("startedBy").isNull()).isTrue();
        var item = review.get("item");
        assertThat(item.get("label").asString()).isEqualTo(ReviewContentStates.CAPTURED_LABEL);
        for (var field : new String[] {"title", "url", "container", "path", "parentId"})
            assertThat(item.path(field).isMissingNode() || item.get(field).isNull())
                    .as(field)
                    .isTrue();
        assertThat(review.get("status").asString()).isNotBlank();
        assertThat(review.get("createdAt").asString()).isNotBlank();
        assertThat(review.path("feedback"))
                .isNotEmpty()
                .allSatisfy(count -> assertThat(count.asInt()).isZero());
    }

    private static JsonNode row(JsonNode page, UUID id) {
        return StreamSupport.stream(page.get("content").spliterator(), false)
                .filter(review -> review.get("id").asString().equals(id.toString()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no review " + id));
    }

    private static List<String> reviewsOf(JsonNode head) {
        return StreamSupport.stream(head.spliterator(), false)
                .map(job -> job.get("reviewId").asString())
                .toList();
    }

    private static List<String> ids(JsonNode page) {
        return StreamSupport.stream(page.get("content").spliterator(), false)
                .map(review -> review.get("id").asString())
                .toList();
    }

    private JsonNode body(String path) {
        return json.readTree(Objects.requireNonNull(get(path)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody()));
    }

    private WebTestClient.ResponseSpec cancel(UUID review) {
        return http.post()
                .uri(root() + "/practices/reviews/" + review + "/cancel")
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scm)))
                .exchange();
    }

    private WebTestClient.ResponseSpec get(String path) {
        return get(http, path);
    }

    private WebTestClient.ResponseSpec get(WebTestClient client, String path) {
        return client.get()
                .uri(root() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scm)))
                .exchange();
    }

    private String root() {
        return "/workspaces/" + scm.workspace().getWorkspaceSlug();
    }
}
