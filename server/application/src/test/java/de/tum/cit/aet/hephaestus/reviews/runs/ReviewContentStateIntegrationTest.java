package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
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
 * decision 3). Its practices, checks, error texts and the name of the board stay with the editor host.
 * Each case keeps a person's review as its control.
 */
class ReviewContentStateIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private WebTestClient http;

    @Autowired
    private CheckRepository checks;

    @Autowired
    private FindingRepository findings;

    private Scenario scm;
    private BoardReviewRows rows;
    private long ws;
    private long developer;
    private Instant at;
    private Instant overviewFrom;
    private ReviewCheck shown;
    private ReviewCheck ofBoard;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scm = data.scenario();
        ws = scm.workspace().getId();
        developer = Objects.requireNonNull(scm.account().getId());
        rows = new BoardReviewRows(jdbc);
        // Yesterday at noon: the overview hides a UTC day with few reviews, so one setup must stay on one day.
        at = Instant.now().truncatedTo(ChronoUnit.DAYS).minus(12, ChronoUnit.HOURS);
        shown = data.operationalCheck(scm, CheckOutcome.NOT_MET, at);
        ofBoard = data.check(data.onOtherWork(scm), CheckOutcome.NOT_MET, at.minusSeconds(60), at.plusSeconds(60));
        // A hidden review counts at the start of its UTC day (ADR 0125 decision 14).
        overviewFrom = at.truncatedTo(ChronoUnit.DAYS);
        rows.asBoardReview(ofBoard.getReviewId());
    }

    @Test
    void shouldListABoardReviewAsMetadataAndNotFindItByThePracticeOfItsChecks() {
        var page = body("/practices/reviews?size=100");
        var hidden = row(page, ofBoard.getReviewId());
        assertHidden(hidden);
        assertShown(row(page, shown.getReviewId()));

        var byPractice = body(
                "/practices/reviews?size=100&practiceSlug=" + scm.practice().getSlug());
        assertThat(ids(byPractice))
                .contains(shown.getReviewId().toString())
                .doesNotContain(ofBoard.getReviewId().toString());
    }

    @Test
    void shouldShowABoardReviewsUsageAndCountOfRunsAsMetadata() {
        data.run(ofBoard.getWorkspaceId(), ofBoard.getReviewId(), at, at, at);
        var detail = body("/practices/reviews/" + ofBoard.getReviewId());

        assertHidden(detail);
        assertThat(detail.path("usage").isObject()).isTrue();
        assertThat(detail.path("jobCount").asInt()).isOne();
        get("/practices/reviews/"
                        + data.check(data.inAnotherWorkspace(scm), CheckOutcome.MET, at)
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

    /** A hidden review's run takes no place in the queue's head (ADR 0125 decision 14). */
    @Test
    void shouldKeepABoardRunOutOfTheQueueHead() {
        var queued = data.queuedReviewOfOnePerson(data.onOtherWork(scm), developer);
        rows.asBoardReview(queued.getId());
        var twin = data.queuedReviewOfOnePerson(scm, developer);
        data.waitingRun(queued, Instant.now());
        data.waitingRun(twin, Instant.now());

        assertThat(reviewsOf(body("/practices/reviews/queue").get("head")))
                .contains(twin.getId().toString())
                .doesNotContain(queued.getId().toString());
    }

    @Test
    void shouldCountBoardRunsInTheOverviewButNotWhatTheyFound() {
        // Five reviews of each audience, so that each figure is shown.
        var boardChecks = new ArrayList<>(List.of(ofBoard));
        for (int i = 0; i < 4; i++) {
            shownCheck();
            var another = shownCheck();
            rows.asBoardReview(another.getReviewId());
            boardChecks.add(another);
        }
        boardChecks.forEach(check -> data.mark(check, CheckMarkKind.INCORRECT, developer));

        var overview = body("/practices/reviews/overview?from=" + overviewFrom + "&to=" + at.plusSeconds(120));

        assertThat(overview.path("reviews").path("complete").asInt()).isEqualTo(10);
        assertThat(overview.path("checks").path("notMet").asInt()).isEqualTo(5);
        assertThat(overview.path("resultsMarkedIncorrect").asInt()).isZero();
    }

    /** A board review's stage times are exact, so no figure holds them (ADR 0125 decision 14). */
    @Test
    void shouldLeaveBoardReviewsOutOfTheTimingFigures() {
        var timed = new ArrayList<>(List.of(shown, ofBoard));
        for (int i = 0; i < 4; i++) {
            timed.add(shownCheck());
        }
        for (var check : timed) {
            JdbcClient.create(PostgreSQLTestContainer.ownerJdbc())
                    .sql("UPDATE review SET work_feedback_at = completed_at WHERE id = :id")
                    .param("id", check.getReviewId())
                    .update();
        }

        var timing = body("/practices/reviews/timing?from=" + at.minusSeconds(120) + "&to=" + at.plusSeconds(120));

        assertThat(timing.path("finished").path("count").asInt()).isEqualTo(5);
    }

    @Test
    void shouldAnswerABoardReviewsResultsAsUnknownAndLeaveThemOutOfTheLists() {
        var problem = findings.findSeen(ws, List.of(ofBoard.getId())).getFirst();
        for (var path : List.of(
                "/practices/reviews/checks/" + ofBoard.getId(),
                "/practices/reviews/checks/" + ofBoard.getId() + "/marks",
                "/practices/reviews/problems/" + problem.getProblemId()))
            get(path).expectStatus().isNotFound().expectBody(Void.class);
        get("/practices/reviews/checks/" + shown.getId()).expectStatus().isOk().expectBody(Void.class);

        assertThat(ids(body("/practices/reviews/checks?size=100")))
                .contains(shown.getId().toString())
                .doesNotContain(ofBoard.getId().toString());
        assertThat(body("/practices/reviews/problems?openOnly=false&reviewId=" + ofBoard.getReviewId())
                        .get("totalElements")
                        .asLong())
                .isZero();
        var counts = body("/practices/reviews/tab-counts");
        assertThat(counts.get("reviews").asLong()).isEqualTo(2);
        assertThat(counts.get("checks").asLong()).isEqualTo(1);
    }

    @Test
    void shouldLeaveABoardCheckOutOfPracticeStandingsAndPlacesOnWork() {
        assertThat(checks.forDevelopersSince(ws, List.of(developer), Instant.EPOCH, false))
                .extracting(check -> check.id())
                .contains(shown.getId())
                .doesNotContain(ofBoard.getId());
        assertThat(checks.placesOnWork(ws, developer, List.of(shown.getReviewId(), ofBoard.getReviewId())))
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

    /** The check of another operational review, on other work, that every reader of the workspace reads. */
    private ReviewCheck shownCheck() {
        return data.operationalCheck(data.onOtherWork(scm), CheckOutcome.NOT_MET, at);
    }

    private static void assertShown(JsonNode review) {
        assertThat(review.get("contentState").asString()).isEqualTo("SHOWN");
        assertThat(review.get("practices")).isNotEmpty();
        assertThat(review.get("checks").isNull()).isFalse();
        assertThat(review.get("item").has("reference")).isTrue();
    }

    private static void assertHidden(JsonNode review) {
        assertThat(review.get("contentState").asString()).isEqualTo("HIDDEN");
        assertThat(review.get("practices")).isEmpty();
        assertThat(review.get("checks").isNull()).isTrue();
        assertThat(review.get("itemVersion").isNull()).isTrue();
        assertThat(review.get("startedBy").isNull()).isTrue();
        var item = review.get("item");
        assertThat(item.get("reference").size()).isEqualTo(1);
        assertThat(item.get("reference").get("availability").asString()).isEqualTo("UNAVAILABLE");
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
