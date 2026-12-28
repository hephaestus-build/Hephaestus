package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.modelcontextprotocol.spec.McpSchema;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * An administrator outside a team reads each time of the team's review as its UTC day, and lists sort and filter the
 * review by that day (ADR 0125 decision 14). A member of the team reads the exact times of the same rows. The person's
 * reviews beside it keep their exact times for both readers.
 */
class HiddenReviewTimesIntegrationTest extends BaseIntegrationTest {
    /** A UTC day in the past; each review of a case is created on it. */
    private static final Instant DAY = Instant.parse("2026-11-20T00:00:00Z");

    private static final Instant HIDDEN_AT = DAY.plus(10, ChronoUnit.HOURS);
    private static final Instant LATER_AT = DAY.plus(12, ChronoUnit.HOURS);
    private static final Instant EARLIER_AT = DAY.plus(8, ChronoUnit.HOURS);

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JdbcTemplate template;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private TeamStorageData submitted;

    @Autowired
    private JsonMapper json;

    @Autowired
    private WebTestClient http;

    @Autowired
    private List<McpTool> tools;

    private Scenario scm;
    private TeamReviewRows rows;
    private UUID team;
    private long ws;
    private long developer;
    private Result ofTeam;
    private Result later;
    private Result earlier;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scm = data.scenario();
        ws = scm.workspace().getId();
        developer = Objects.requireNonNull(scm.account().getId());
        rows = new TeamReviewRows(jdbc);
        rows.teamMentoring(ws, true);
        team = rows.team(ws, Objects.requireNonNull(data.member(ws).getId()));
        ofTeam = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, HIDDEN_AT);
        rows.readBy(ofTeam.getReviewId(), team);
        later = data.result(scm, ResultOutcome.MET, LATER_AT);
        earlier = data.result(data.onOtherWork(scm), ResultOutcome.MET, EARLIER_AT);
        var createdAt = Map.of(
                ofTeam.getReviewId(), HIDDEN_AT, later.getReviewId(), LATER_AT, earlier.getReviewId(), EARLIER_AT);
        createdAt.forEach((review, created) -> jdbc.sql(
                        "UPDATE review SET ordered_at = :ordered, created_at = :created, completed_at = :completed"
                                + " WHERE id = :id")
                .param("ordered", Timestamp.from(created.minusSeconds(60)))
                .param("created", Timestamp.from(created))
                .param("completed", Timestamp.from(created.plusSeconds(1800)))
                .param("id", review)
                .update());
    }

    @AfterEach
    void clearTheToolContext() {
        WorkspaceContextHolder.clearContext();
        SecurityContextHolder.clearContext();
    }

    /** R1 to R3: the list row of a hidden review carries UTC days and no batch. */
    @Test
    void shouldListAHiddenReviewWithItsTimesAsUtcDaysAndNoBatch() {
        var batch = batch(ofTeam);
        var sealed = sealedAt(ofTeam);

        var hidden = row(body("/practices/reviews?size=100"), ofTeam.getReviewId());
        assertThat(hidden.get("contentState").asString()).isEqualTo("HIDDEN");
        assertThat(time(hidden, "createdAt")).isEqualTo(DAY);
        assertThat(time(hidden, "orderedAt")).isEqualTo(DAY);
        assertThat(time(hidden, "completedAt")).isEqualTo(DAY);
        assertThat(time(hidden, "sealedAt")).isEqualTo(day(sealed));
        assertThat(hidden.hasNonNull("batchId")).isFalse();
        assertThat(time(row(body("/practices/reviews?size=100"), later.getReviewId()), "createdAt"))
                .as("a shown review keeps its exact time")
                .isEqualTo(LATER_AT);

        joinTeam();
        var shown = row(body("/practices/reviews?size=100"), ofTeam.getReviewId());
        assertThat(shown.get("contentState").asString()).isEqualTo("SHOWN");
        assertThat(time(shown, "createdAt")).isEqualTo(HIDDEN_AT);
        assertThat(time(shown, "orderedAt")).isEqualTo(HIDDEN_AT.minusSeconds(60));
        assertThat(time(shown, "completedAt")).isEqualTo(HIDDEN_AT.plusSeconds(1800));
        assertThat(time(shown, "sealedAt")).isEqualTo(sealed);
        assertThat(shown.get("batchId").asString()).isEqualTo(batch.toString());
    }

    /**
     * R5 and R6: the detail of a hidden review, and the times of its jobs, carry UTC days. The job is on its second
     * attempt, so it no longer has the first start, and the review still names it.
     */
    @Test
    void shouldShowAHiddenReviewsDetailAndJobTimesAsUtcDays() {
        var job = data.job(ofTeam, HIDDEN_AT);
        jdbc.sql("UPDATE review SET checks = checks || jsonb_build_object('startedAt', CAST(:started AS text))"
                        + " WHERE id = :id")
                .param("started", HIDDEN_AT.plusSeconds(30).toString())
                .param("id", ofTeam.getReviewId())
                .update();
        jdbc.sql("UPDATE review_job SET attempt = 1, started_at = :started, completed_at = :completed WHERE id = :id")
                .param("started", Timestamp.from(HIDDEN_AT.plusSeconds(90)))
                .param("completed", Timestamp.from(HIDDEN_AT.plusSeconds(900)))
                .param("id", job)
                .update();
        var path = "/practices/reviews/" + ofTeam.getReviewId();

        var hidden = body(path);
        assertThat(hidden.get("contentState").asString()).isEqualTo("HIDDEN");
        for (var field : List.of("createdAt", "orderedAt", "completedAt"))
            assertThat(time(hidden, field)).as(field).isEqualTo(DAY);
        var hiddenJob = hidden.path("runtime").path("jobs").get(0);
        for (var field : List.of("availableAt", "startedAt", "completedAt"))
            assertThat(time(hiddenJob, field)).as(field).isEqualTo(DAY);
        assertThat(time(hidden.path("runtime"), "firstStartedAt")).isEqualTo(DAY);

        joinTeam();
        var shown = body(path);
        assertThat(time(shown, "createdAt")).isEqualTo(HIDDEN_AT);
        var shownJob = shown.path("runtime").path("jobs").get(0);
        assertThat(time(shownJob, "availableAt")).isEqualTo(HIDDEN_AT);
        assertThat(time(shownJob, "startedAt")).isEqualTo(HIDDEN_AT.plusSeconds(90));
        assertThat(time(shown.path("runtime"), "firstStartedAt")).isEqualTo(HIDDEN_AT.plusSeconds(30));
        assertThat(time(shownJob, "completedAt")).isEqualTo(HIDDEN_AT.plusSeconds(900));
    }

    /** R7 and R8: the MCP review tools serialize the days that the routes show. */
    @Test
    void shouldGiveTheReviewToolsAHiddenReviewsTimesAsUtcDays() {
        asTheAdministrator();
        var listed = StreamSupport.stream(
                        call(
                                        "list_reviews",
                                        Map.of(
                                                "from",
                                                DAY.toString(),
                                                "to",
                                                DAY.plus(1, ChronoUnit.DAYS).toString()))
                                .path("reviews")
                                .spliterator(),
                        false)
                .filter(review ->
                        review.get("id").asString().equals(ofTeam.getReviewId().toString()))
                .findFirst()
                .orElseThrow();
        assertThat(listed.get("contentState").asString()).isEqualTo("HIDDEN");
        assertThat(time(listed, "createdAt")).isEqualTo(DAY);
        assertThat(time(listed, "completedAt")).isEqualTo(DAY);

        var got = call("get_review", Map.of("reviewId", ofTeam.getReviewId().toString()));
        assertThat(time(got, "createdAt")).isEqualTo(DAY);
        assertThat(time(got, "completedAt")).isEqualTo(DAY);
        assertThat(got.path("practices")).isEmpty();

        joinTeam();
        assertThat(time(
                        call(
                                "get_review",
                                Map.of("reviewId", ofTeam.getReviewId().toString())),
                        "createdAt"))
                .isEqualTo(HIDDEN_AT);
    }

    @ParameterizedTest
    @EnumSource(
            value = CandidateRefusal.class,
            names = {"ABSENCE_NOT_SEARCHED", "SOURCE_UNAVAILABLE", "MET_COVERAGE_INCOMPLETE"})
    void shouldGiveTheToolOnlyThePracticeProgressThatThePageShows(CandidateRefusal refusal) {
        joinTeam();
        for (boolean teamReview : List.of(true, false)) {
            var work = data.onOtherWork(scm);
            var kept = data.result(
                    work, ResultOutcome.MET, LATER_AT, ReviewStatus.PARTIAL, ReviewStopReason.RESULT_WITHHELD);
            var id = kept.getReviewId();
            if (teamReview) rows.readBy(id, team);
            // Admission refuses the second practice's only candidate. Closure leaves the reason on its item.
            data.withheldAtCreation(work, kept);
            assertThat(template.update(
                            "UPDATE review_item SET reason=? WHERE review_id=? AND state='WITHHELD'",
                            refusal.wireValue(),
                            id))
                    .isOne();
            assertThat(template.update(
                            "UPDATE review_practice SET status='DONE' WHERE review_id=? AND status='QUEUED'", id))
                    .isOne();
            var detail = body("/practices/reviews/" + id);
            var listed = row(body("/practices/reviews?size=100"), id);
            var page = detail.path("live");
            asTheAdministrator();
            var answer = call("get_review", Map.of("reviewId", id.toString()));
            assertThat(answer.propertyNames())
                    .containsExactlyInAnyOrder(
                            "id",
                            "contentState",
                            "kind",
                            "origin",
                            "status",
                            "createdAt",
                            "completedAt",
                            "stopReason",
                            "item",
                            "practices",
                            "linkedIssueNotes",
                            "jobCount",
                            "activeJobCount");
            assertThat(answer.path("status")).isEqualTo(page.path("status"));
            assertThat(answer.path("status").asString()).isEqualTo("PARTIAL");
            assertThat(answer.path("practices")).hasSize(2);
            var expected = teamReview ? refusal.wireValue() : "RESULT_WITHHELD";
            var practice = refusedPractice(answer, "reasonCode", teamReview ? refusal.name() : "RESULT_WITHHELD");
            var shown = refusedPractice(page, "reason", expected);
            assertThat(refusedPractice(detail, "reason", expected).path("practiceSlug"))
                    .isEqualTo(shown.path("slug"));
            assertThat(refusedPractice(listed, "reason", expected).path("practiceSlug"))
                    .isEqualTo(shown.path("slug"));
            assertThat(practice.path("slug")).isEqualTo(shown.path("slug"));
            assertThat(practice.path("status")).isEqualTo(shown.path("status"));
            assertThat(practice.path("status").asString()).isEqualTo("DONE");
            assertThat(practice.propertyNames())
                    .containsExactlyInAnyOrder("slug", "status", "reasonCode", "listed", "finished");
            if (teamReview) {
                assertThat(practice.path("listed")).isEqualTo(shown.path("listed"));
                assertThat(practice.path("finished")).isEqualTo(shown.path("finished"));
            } else {
                assertThat(practice.path("listed").isNull()).isTrue();
                assertThat(practice.path("finished").isNull()).isTrue();
                assertThat(List.of(detail, listed, answer).toString())
                        .doesNotContain(refusal.wireValue(), refusal.name());
            }
        }
    }

    private static JsonNode refusedPractice(JsonNode review, String field, String expected) {
        var practices = review.path("practices");
        assertThat(practices).hasSize(2);
        assertThat(practices).filteredOn(row -> !row.hasNonNull(field)).hasSize(1);
        return StreamSupport.stream(practices.spliterator(), false)
                .filter(row -> expected.equals(row.path(field).asString(null)))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing practice reason " + expected + " in " + practices));
    }

    /**
     * R13: a hidden review sorts by its UTC day, so its place among the shown reviews of that day tells nothing of
     * its time. A member sorts it by its exact time.
     */
    @Test
    void shouldSortAHiddenReviewByItsUtcDay() {
        var ofDay = List.of(ofTeam.getReviewId(), later.getReviewId(), earlier.getReviewId());
        var window = "&from=" + DAY + "&to=" + DAY.plus(1, ChronoUnit.DAYS);

        assertThat(ids(body("/practices/reviews?size=100" + window), ofDay))
                .containsExactly(later.getReviewId(), earlier.getReviewId(), ofTeam.getReviewId());
        assertThat(ids(body("/practices/reviews?size=100&sort=OLDEST" + window), ofDay))
                .containsExactly(ofTeam.getReviewId(), earlier.getReviewId(), later.getReviewId());

        joinTeam();
        assertThat(ids(body("/practices/reviews?size=100" + window), ofDay))
                .containsExactly(later.getReviewId(), ofTeam.getReviewId(), earlier.getReviewId());
    }

    /** R14: a time window matches a hidden review by its UTC day, and the page's total agrees. */
    @Test
    void shouldMatchAHiddenReviewToATimeWindowByItsUtcDayOnly() {
        var aroundIt =
                "/practices/reviews?size=100&from=" + HIDDEN_AT.minusSeconds(60) + "&to=" + HIDDEN_AT.plusSeconds(60);
        var dayStart = "/practices/reviews?size=100&from=" + DAY + "&to=" + DAY.plusSeconds(60);

        var around = body(aroundIt);
        assertThat(ids(around)).doesNotContain(ofTeam.getReviewId());
        assertThat(around.get("totalElements").asLong()).isEqualTo(ids(around).size());
        var start = body(dayStart);
        assertThat(ids(start)).contains(ofTeam.getReviewId());
        assertThat(start.get("totalElements").asLong()).isEqualTo(ids(start).size());

        joinTeam();
        assertThat(ids(body(aroundIt))).contains(ofTeam.getReviewId());
        assertThat(ids(body(dayStart))).doesNotContain(ofTeam.getReviewId());
    }

    /** A private review is hidden from an administrator like a team's review, also in its place and its time window. */
    @Test
    void shouldListAPrivateReviewByItsUtcDay() {
        long asker = Objects.requireNonNull(data.member(ws).getId());
        var hidden = new PrivateReviewRows(template, transactions, submitted)
                .review(data.onOtherWork(scm), asker, "Return the cup", HIDDEN_AT)
                .reviewId();
        jdbc.sql("UPDATE review SET created_at = :created WHERE id = :id")
                .param("created", Timestamp.from(HIDDEN_AT))
                .param("id", hidden)
                .update();

        assertThat(time(row(body("/practices/reviews?size=100"), hidden), "createdAt"))
                .isEqualTo(DAY);
        assertThat(ids(body("/practices/reviews?size=100&from=" + HIDDEN_AT.minusSeconds(60) + "&to="
                        + HIDDEN_AT.plusSeconds(60))))
                .doesNotContain(hidden);
        assertThat(ids(body("/practices/reviews?size=100&from=" + DAY + "&to=" + DAY.plusSeconds(60))))
                .contains(hidden);
        assertThat(ids(
                        body("/practices/reviews?size=100"),
                        List.of(hidden, later.getReviewId(), earlier.getReviewId())))
                .containsExactly(later.getReviewId(), earlier.getReviewId(), hidden);
    }

    /** R16: the overview counts a hidden review on its UTC day, with every other review of that day. */
    @Test
    void shouldCountAHiddenReviewInTheOverviewOnItsUtcDay() {
        morePersonReviewsOfTheDay(2);
        var aroundIt =
                "/practices/reviews/overview?from=" + HIDDEN_AT.minusSeconds(60) + "&to=" + HIDDEN_AT.plusSeconds(60);
        var dayBefore = "/practices/reviews/overview?from=" + DAY.minus(1, ChronoUnit.DAYS) + "&to=" + DAY;

        assertThat(overviewReviews(body(aroundIt))).isEqualTo(5);
        assertThat(overviewReviews(body(dayBefore))).isZero();

        joinTeam();
        assertThat(overviewReviews(body(aroundIt))).isEqualTo(5);
    }

    /** R17: the timing of the reviews leaves out a hidden review, whose durations are exact timings. */
    @Test
    void shouldLeaveAHiddenReviewOutOfTheTimings() {
        morePersonReviewsOfTheDay(3);
        var ofDay = "/practices/reviews/timing?from=" + DAY + "&to=" + DAY.plus(1, ChronoUnit.DAYS);

        assertThat(body(ofDay).path("asked").get("count").asLong()).isEqualTo(5);

        joinTeam();
        assertThat(body(ofDay).path("asked").get("count").asLong()).isEqualTo(6);
    }

    /** R18: an all-time range starts at the first review's UTC day. */
    @Test
    void shouldStartAnAllTimeRangeAtTheFirstReviewsUtcDay() {
        jdbc.sql("UPDATE review SET created_at = created_at - interval '1 day' WHERE id = :id")
                .param("id", ofTeam.getReviewId())
                .update();
        var firstDay = DAY.minus(1, ChronoUnit.DAYS);

        assertThat(time(body("/practices/reviews/overview?allTime=true"), "from"))
                .isEqualTo(firstDay);
        assertThat(time(body("/practices/reviews/timing?allTime=true"), "from")).isEqualTo(firstDay);

        joinTeam();
        assertThat(time(body("/practices/reviews/overview?allTime=true"), "from"))
                .isEqualTo(firstDay);
    }

    /** More completed reviews of the person on the same day, so a figure of that day is not withheld. */
    private void morePersonReviewsOfTheDay(int count) {
        for (int i = 0; i < count; i++) {
            var result = data.result(data.onOtherWork(scm), ResultOutcome.MET, LATER_AT.plusSeconds(i));
            jdbc.sql("UPDATE review SET created_at = :created, completed_at = :completed WHERE id = :id")
                    .param("created", Timestamp.from(LATER_AT.plusSeconds(i)))
                    .param("completed", Timestamp.from(LATER_AT.plusSeconds(1800 + i)))
                    .param("id", result.getReviewId())
                    .update();
        }
    }

    /** The completed reviews that an overview counts, checked against the sum of its buckets. */
    private static long overviewReviews(JsonNode overview) {
        long complete = overview.path("reviews").get("complete").asLong();
        long bucketed = StreamSupport.stream(overview.get("buckets").spliterator(), false)
                .mapToLong(bucket -> bucket.get("reviews").asLong())
                .sum();
        assertThat(bucketed).as("the buckets' reviews").isEqualTo(complete);
        return complete;
    }

    /**
     * R11 and R12: a hidden review's job counts in waiting, but takes no place in the head and no part in the oldest
     * wait, because its place among exact waits would bound its own. A member of the team sees it at its exact time.
     */
    @Test
    void shouldCountAHiddenReviewsWaitButGiveItNoPlaceInTheQueue() {
        var queued = data.queuedReviewOfOnePerson(data.onOtherWork(scm), developer);
        rows.readBy(queued.getId(), team);
        var twin = data.queuedReviewOfOnePerson(scm, developer);
        waitSince(queued.getId(), HIDDEN_AT);
        waitSince(twin.getId(), LATER_AT);

        var outside = body("/practices/reviews/queue");
        assertThat(headReviews(outside)).contains(twin.getId()).doesNotContain(queued.getId());
        assertThat(time(byReview(outside.get("head"), twin.getId()), "since")).isEqualTo(LATER_AT);
        assertThat(time(outside, "oldestWaitingSince")).isEqualTo(LATER_AT);
        assertThat(outside.get("waiting").asLong()).isEqualTo(2);
        assertThat(body("/practices/reviews?queueState=WAITING")
                        .get("totalElements")
                        .asLong())
                .isEqualTo(2);

        joinTeam();
        var member = body("/practices/reviews/queue");
        assertThat(headReviews(member)).containsExactly(queued.getId(), twin.getId());
        assertThat(time(byReview(member.get("head"), queued.getId()), "since")).isEqualTo(HIDDEN_AT);
        assertThat(time(member, "oldestWaitingSince")).isEqualTo(HIDDEN_AT);
        assertThat(member.get("waiting").asLong()).isEqualTo(2);
    }

    /**
     * Health decides a stall from every review. An administrator outside the team gets the count, and no wait, review,
     * item or person of the team's review. A member of the team gets the wait too.
     */
    @Test
    void shouldReportAStallOfOnlyHiddenReviewsWithCountsAndNoDetail() {
        var queued = data.queuedReviewOfOnePerson(data.onOtherWork(scm), developer);
        rows.readBy(queued.getId(), team);
        waitSince(queued.getId(), Instant.now().minus(3, ChronoUnit.HOURS));
        asTheAdministrator();

        var outside = call("get_review_health", Map.of());
        var stall = stall(outside);
        assertThat(stall.get("evidence").get("waiting").asLong()).isOne();
        assertThat(stall.get("evidence").get("oldestWaitSeconds").isNull()).isTrue();
        assertThat(outside.toString()).doesNotContain(queued.getId().toString(), "reviewId", "item", "person");

        joinTeam();
        var member = stall(call("get_review_health", Map.of()));
        assertThat(member.get("evidence").get("oldestWaitSeconds").asDouble()).isGreaterThan(3 * 3600 - 60);
    }

    private static JsonNode stall(JsonNode health) {
        return health.get("problems")
                .valueStream()
                .filter(problem -> problem.get("code").asString().equals("QUEUE_STALLED"))
                .findFirst()
                .orElseThrow();
    }

    private void waitSince(UUID review, Instant at) {
        jdbc.sql("UPDATE agent_run SET available_at = :at WHERE id IN (SELECT run_id FROM review_job WHERE"
                        + " workspace_id = :ws AND review_id = :review)")
                .param("at", Timestamp.from(at))
                .param("ws", ws)
                .param("review", review)
                .update();
    }

    private UUID batch(Result result) {
        var id = UUID.randomUUID();
        jdbc.sql("INSERT INTO review_batch(id, workspace_id, kind, from_at, to_at, requested_by_account_id)"
                        + " VALUES(:id, :ws, 'scm.pull_request', :from, :to, :account)")
                .param("id", id)
                .param("ws", ws)
                .param("from", Timestamp.from(DAY.minus(7, ChronoUnit.DAYS)))
                .param("to", Timestamp.from(DAY))
                .param("account", developer)
                .update();
        // Only a backfill or a schedule fills a batch.
        jdbc.sql("UPDATE review SET origin = 'BACKFILL', requested_by_id = NULL, batch_id = :batch WHERE id = :id")
                .param("batch", id)
                .param("id", result.getReviewId())
                .update();
        return id;
    }

    private @Nullable Instant sealedAt(Result result) {
        return jdbc.sql("SELECT sealed_at FROM review WHERE id = :id")
                .param("id", result.getReviewId())
                .query(OffsetDateTime.class)
                .optional()
                .map(OffsetDateTime::toInstant)
                .orElse(null);
    }

    private void joinTeam() {
        rows.join(ws, team, developer);
    }

    /** The context that the MCP endpoint sets for the workspace's administrator before a tool runs. */
    private void asTheAdministrator() {
        WorkspaceContextHolder.setContext(
                WorkspaceContext.fromWorkspace(scm.workspace(), Set.of(Membership.WorkspaceRole.ADMIN), null));
        var jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(Long.toString(developer))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    /** The structured result of the workspace's MCP tool {@code name}, called as the MCP endpoint calls it. */
    private JsonNode call(String name, Map<String, Object> arguments) {
        McpSchema.CallToolResult result = tools.stream()
                .filter(tool -> tool.definition().name().equals(name))
                .findFirst()
                .orElseThrow()
                .call(arguments);
        assertThat(result.isError()).as("the tool's error").isNotEqualTo(true);
        return McpTools.withNulls(json).valueToTree(result.structuredContent());
    }

    private static @Nullable Instant day(@Nullable Instant at) {
        return at == null ? null : at.truncatedTo(ChronoUnit.DAYS);
    }

    private static @Nullable Instant time(JsonNode node, String field) {
        var value = node.get(field);
        return value == null || value.isNull() ? null : Instant.parse(value.asString());
    }

    private static JsonNode row(JsonNode page, UUID id) {
        return StreamSupport.stream(page.get("content").spliterator(), false)
                .filter(review -> review.get("id").asString().equals(id.toString()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no review " + id));
    }

    private static JsonNode byReview(JsonNode head, UUID reviewId) {
        return StreamSupport.stream(head.spliterator(), false)
                .filter(job -> job.get("reviewId").asString().equals(reviewId.toString()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no job of review " + reviewId));
    }

    private static List<UUID> headReviews(JsonNode queue) {
        return StreamSupport.stream(queue.get("head").spliterator(), false)
                .map(job -> UUID.fromString(job.get("reviewId").asString()))
                .toList();
    }

    private static List<UUID> ids(JsonNode page) {
        return StreamSupport.stream(page.get("content").spliterator(), false)
                .map(review -> UUID.fromString(review.get("id").asString()))
                .toList();
    }

    /** The ids of {@code page} that are in {@code of}, in the page's order. */
    private static List<UUID> ids(JsonNode page, List<UUID> of) {
        return ids(page).stream().filter(of::contains).toList();
    }

    private JsonNode body(String path) {
        return json.readTree(Objects.requireNonNull(http.get()
                .uri("/workspaces/" + scm.workspace().getWorkspaceSlug() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scm)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody()));
    }
}
