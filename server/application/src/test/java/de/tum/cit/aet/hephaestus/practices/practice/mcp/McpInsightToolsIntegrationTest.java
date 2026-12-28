package de.tum.cit.aet.hephaestus.practices.practice.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.mcp.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.reviews.review.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepFixtures;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepStatus;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;

@TestPropertySource(properties = "hephaestus.auth.dev-login-enabled=true")
@Import(MonitoredPullRequestData.class)
class McpInsightToolsIntegrationTest extends RealAuthIntegrationTest {

    private static final String QUEUE = "get_review_queue";
    private static final String TIMING = "get_review_timing";
    private static final String HEALTH = "get_review_health";
    private static final String STEPS = "list_review_steps";
    private static final String STEP = "get_review_step";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private MembershipRepository memberships;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MonitoredPullRequestData pulls;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Clock clock;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    private McpAuthorizationFlow flow;
    private Scenario local;
    private String accessToken;
    private String signedInCookie;
    private Instant now;

    @BeforeEach
    void connectAReadOnlyClient() {
        local = data.scenario();
        now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        flow = new McpAuthorizationFlow(webTestClient, cookieName);
        String cookie =
                flow.signIn("mcp-insights-" + UUID.randomUUID().toString().substring(0, 8));
        signedInCookie = cookie;
        var membership = new Membership();
        membership.setWorkspace(local.workspace());
        membership.setId(new Membership.Id(local.workspace().getId(), McpAuthorizationFlow.accountId(cookie)));
        membership.setRole(Membership.WorkspaceRole.ADMIN);
        memberships.save(membership);
        accessToken = flow.connect(cookie, local.workspace().getWorkspaceSlug()).accessToken();
    }

    @Test
    void shouldReturnOnlyThisWorkspacesQueueFactsAndNoProgressOrPersonFields() {
        Instant since = now.minusSeconds(900);
        UUID waiting = waiting(local, since);
        var held = data.result(data.onOtherWork(local), ResultOutcome.MET, now.minusSeconds(800), ReviewStatus.QUEUED);
        data.activeJob(held, "QUEUED", AgentRunHold.BUDGET);
        var running =
                data.result(data.onOtherWork(local), ResultOutcome.MET, now.minusSeconds(700), ReviewStatus.RUNNING);
        data.activeJob(running, "RUNNING", null);
        finished(data.onOtherWork(local), 60);
        var foreign = data.inAnotherWorkspace(local);
        waiting(foreign, since.minusSeconds(300));
        finished(data.onOtherWork(foreign), 300);

        JsonNode queue = result(QUEUE, "{}");
        assertThat(queue.propertyNames())
                .containsExactlyInAnyOrder(
                        "asOf",
                        "running",
                        "waiting",
                        "oldestWaitingSince",
                        "heldForBudget",
                        "head",
                        "finishedLastHour",
                        "finishedLastDay",
                        "finishedPerHourLastDay");
        assertThat(queue.path("running").asLong()).isOne();
        assertThat(queue.path("waiting").asLong()).isOne();
        assertThat(queue.path("heldForBudget").asLong()).isOne();
        assertThat(queue.path("oldestWaitingSince").asString()).isEqualTo(since.toString());
        assertThat(queue.path("finishedLastHour").asLong()).isOne();
        assertThat(queue.path("finishedLastDay").asLong()).isOne();
        assertThat(queue.path("finishedPerHourLastDay").asDouble()).isEqualTo(1 / 24.0);
        JsonNode head = queue.path("head");
        assertThat(head.size()).isEqualTo(3);
        JsonNode first = head.path(0);
        assertThat(first.path("reviewId").asString()).isEqualTo(waiting.toString());
        assertThat(first.path("status").asString()).isEqualTo("QUEUED");
        assertThat(first.path("since").asString()).isEqualTo(since.toString());
        assertThat(first.path("item").path("id").asString())
                .isEqualTo(Long.toString(local.item().getId()));
        for (JsonNode row : head) {
            assertThat(row.propertyNames())
                    .containsExactlyInAnyOrder("reviewId", "status", "heldForBudget", "item", "since");
            assertThat(row.path("item").propertyNames()).containsExactlyInAnyOrder("id", "kind", "provider", "label");
            assertThat(row.path("heldForBudget").asBoolean())
                    .isEqualTo(row.path("reviewId")
                            .asString()
                            .equals(held.getReviewId().toString()));
        }
    }

    @Test
    void shouldReturnOnlyThisWorkspacesTimingFactsAndNoPersonOrFeedbackFields() {
        waiting(local, now.minusSeconds(900));
        for (int i = 0; i < 5; i++) {
            finished(data.onOtherWork(local), 60);
        }
        var foreign = data.inAnotherWorkspace(local);
        waiting(foreign, now.minusSeconds(1200));
        finished(data.onOtherWork(foreign), 300);

        JsonNode timing = result(TIMING, "{}");
        assertWindow(timing, 7);
        assertThat(timing.propertyNames())
                .containsExactlyInAnyOrder(
                        "from",
                        "to",
                        "asked",
                        "queue",
                        "preparation",
                        "model",
                        "posted",
                        "total",
                        "totalShares",
                        "finished",
                        "finishedShares",
                        "waitingLong",
                        "finishedAfterMerge");
        for (String stage : List.of("asked", "queue", "preparation", "model", "posted", "total", "finished")) {
            assertThat(timing.path(stage).propertyNames()).containsExactlyInAnyOrder("medianSeconds", "p90Seconds");
        }
        assertThat(timing.path("finished").path("medianSeconds").asDouble()).isEqualTo(60);
        assertThat(timing.path("finished").path("p90Seconds").asDouble()).isEqualTo(60);
        assertThat(timing.path("totalShares").isNull()).isTrue();
        assertThat(timing.path("finishedShares").isNull()).isTrue();
        assertThat(timing.path("waitingLong").asLong()).isOne();
        assertThat(timing.path("finishedAfterMerge").asLong()).isZero();
        assertThat(timing.has("read")).isFalse();
        assertThat(timing.has("feedbackWithheldAsMerged")).isFalse();
    }

    @Test
    void shouldSupportOnlyTheThreeTimingWindows() {
        for (int days : List.of(7, 30, 90)) {
            assertWindow(result(TIMING, "{\"days\":" + days + "}"), days);
        }
        for (String arguments : List.of("{\"days\":0}", "{\"days\":14}", "{\"days\":7.5}", "{\"allTime\":true}")) {
            assertRefused(TIMING, arguments);
        }
    }

    @Test
    void shouldGiveTheStepsOfAReviewWithoutWhatTheyGaveBack() {
        String words = "SENTINEL_WORDS_OF_THE_WORK";
        var review = data.operationalResult(pulls.of(local), ResultOutcome.MET, now);
        long workspace = Objects.requireNonNull(local.workspace().getId());
        var job = data.job(review);
        ReviewStepFixtures.copied(workspace, job, "[]", "[]");
        // A round has its number, counted over all steps, in both answers.
        ReviewStepFixtures.store(workspace, job, "read[" + "a".repeat(32) + "]", ReviewStepStatus.SUCCEEDED, null);
        var step = ReviewStepFixtures.store(
                workspace,
                job,
                "read[" + "b".repeat(32) + "]",
                ReviewStepStatus.SUCCEEDED,
                "{\"key\":\"%s\",\"output\":\"%s\",\"error\":\"%s\"}".formatted(words, words, words));

        JsonNode list = result(STEPS, "{\"reviewId\":\"%s\"}".formatted(review.getReviewId()));
        JsonNode one = result(STEP, "{\"reviewId\":\"%s\",\"stepId\":\"%s\"}".formatted(review.getReviewId(), step));

        assertThat(list.path("contentState").asString()).isEqualTo("SHOWN");
        assertThat(list.path("steps").valueStream().map(row -> row.path("path").asString()))
                .containsExactly("read[1]", "read[2]");
        assertThat(list.path("steps").path(1)).isEqualTo(one.path("step"));
        assertThat(one.path("step").propertyNames())
                .containsExactlyInAnyOrder(
                        "id",
                        "jobId",
                        "attempt",
                        "path",
                        "name",
                        "kind",
                        "practiceSlug",
                        "practiceName",
                        "state",
                        "reasonCode",
                        "startedAt",
                        "endedAt",
                        "contents");
        assertThat(one.path("step").path("id").asString()).isEqualTo(step.toString());
        assertThat(one.path("step").path("contents").asString()).isEqualTo("STORED");
        assertThat(one.propertyNames()).containsExactly("step");
        assertThat(list.toString() + one).doesNotContain(words);

        var foreign = data.operationalResult(data.inAnotherWorkspace(local), ResultOutcome.MET, now);
        assertRefused(STEPS, "{\"reviewId\":\"%s\"}".formatted(foreign.getReviewId()));
        var foreignStep = ReviewStepFixtures.store(
                foreign.getWorkspaceId(), data.job(foreign), "read", ReviewStepStatus.SUCCEEDED, null);
        for (var asked : List.of(
                List.of(foreign.getReviewId(), foreignStep),
                List.of(foreign.getReviewId(), step),
                List.of(review.getReviewId(), foreignStep)))
            assertRefused(STEP, "{\"reviewId\":\"%s\",\"stepId\":\"%s\"}".formatted(asked.getFirst(), asked.getLast()));
    }

    @Test
    void shouldGiveNoStepsOfAPersonalReview() {
        var review = data.result(data.onOtherWork(local), ResultOutcome.MET, now);
        var step = ReviewStepFixtures.store(
                review.getWorkspaceId(), data.job(review), "read", ReviewStepStatus.SUCCEEDED, null);

        JsonNode list = result(STEPS, "{\"reviewId\":\"%s\"}".formatted(review.getReviewId()));

        assertThat(list.path("contentState").asString()).isEqualTo("HIDDEN");
        assertThat(list.path("steps").isEmpty()).isTrue();
        assertRefused(STEP, "{\"reviewId\":\"%s\",\"stepId\":\"%s\"}".formatted(review.getReviewId(), step));
    }

    @Test
    void shouldReportOnlyThisWorkspacesStallWithoutIdentifyingAnyone() {
        var foreign = data.inAnotherWorkspace(local);
        waiting(foreign, now.minusSeconds(7200));
        waiting(data.onOtherWork(foreign), now.minusSeconds(7100));
        assertThat(problemCodes(result(HEALTH, "{}"))).doesNotContain("QUEUE_STALLED");

        waiting(local, now.minusSeconds(2400));

        var health = result(HEALTH, "{}");
        assertThat(health.propertyNames()).containsExactly("problems");
        var stall = health.path("problems")
                .valueStream()
                .filter(problem -> problem.path("code").asString().equals("QUEUE_STALLED"))
                .findFirst()
                .orElseThrow();
        assertThat(stall.propertyNames()).containsExactlyInAnyOrder("code", "severity", "evidence", "drillDown");
        assertThat(stall.path("drillDown").asString()).isEqualTo(QUEUE);
        var evidence = stall.path("evidence");
        assertThat(evidence.propertyNames())
                .containsExactlyInAnyOrder(
                        "waiting", "oldestWaitSeconds", "finishedLastHour", "queueP90Seconds", "dispatch");
        assertThat(evidence.path("waiting").asLong()).isOne();
        assertThat(evidence.path("oldestWaitSeconds").asDouble()).isBetween(2400.0, 2500.0);
        assertThat(evidence.path("finishedLastHour").asLong()).isZero();
        assertThat(health.toString()).doesNotContain("\"accountId\"", "\"person\"", "\"personId\"");
    }

    @Test
    void shouldNameThePracticeThatAMissingReviewModelStops() {
        var noModel = result(HEALTH, "{}")
                .path("problems")
                .valueStream()
                .filter(problem -> problem.path("code").asString().equals("NO_MODEL"))
                .findFirst()
                .orElseThrow();

        assertThat(noModel.path("evidence").path("slugs").valueStream().map(JsonNode::asString))
                .contains(local.practice().getSlug());
    }

    @Test
    void shouldRefuseReviewItemAndPersonFilters() {
        for (String tool : List.of(QUEUE, TIMING, HEALTH)) {
            for (String key : List.of("reviewId", "itemId", "accountId", "personId", "workspaceId")) {
                assertRefused(tool, "{\"" + key + "\":\"1\"}");
            }
        }
    }

    @Test
    void shouldRefuseTheReviewOperationToolsToAMemberWhoIsNotAnAdmin() {
        var membership = memberships
                .findByWorkspace_IdAndId_AccountId(
                        local.workspace().getId(), McpAuthorizationFlow.accountId(signedInCookie))
                .orElseThrow();
        membership.setRole(Membership.WorkspaceRole.MEMBER);
        memberships.save(membership);

        for (String tool : List.of(QUEUE, TIMING, HEALTH)) {
            var refused = response(call(tool, "{}")).path("result");
            assertThat(refused.path("isError").asBoolean()).as(tool).isTrue();
            assertThat(refused.path("content").path(0).path("text").asString())
                    .isEqualTo("Your role in this workspace does not allow this tool. Only a workspace admin or owner"
                            + " can use it: ask an owner to make you an admin, or connect the client with an admin's"
                            + " account.");
        }
    }

    @Test
    void shouldListTheReviewOperationToolsWithClosedInputsForAReadGrant() {
        JsonNode tools = response("""
            {"jsonrpc": "2.0", "id": 1, "method": "tools/list", "params": {}}
            """).path("result").path("tools");
        for (String name : List.of(QUEUE, TIMING, HEALTH)) {
            var tool = tools.valueStream()
                    .filter(candidate -> candidate.path("name").asString().equals(name))
                    .findFirst()
                    .orElseThrow();
            JsonNode input = tool.path("inputSchema");
            assertThat(input.path("additionalProperties").asBoolean(true)).isFalse();
            if (name.equals(TIMING)) {
                assertThat(input.path("properties").propertyNames()).containsExactly("days");
            } else {
                assertThat(input.path("properties").propertyNames()).isEmpty();
            }
            if (name.equals(QUEUE)) {
                assertThat(tool.path("outputSchema")
                                .path("properties")
                                .path("head")
                                .path("maxItems")
                                .asInt())
                        .isEqualTo(5);
            }
            if (name.equals(HEALTH)) {
                var codes = tool.path("outputSchema")
                        .path("properties")
                        .path("problems")
                        .path("items")
                        .path("properties")
                        .path("code")
                        .path("enum");
                assertThat(codes.valueStream().map(JsonNode::asString).toList())
                        .containsExactlyInAnyOrder(
                                "QUEUE_STALLED",
                                "QUEUE_HELD_FOR_BUDGET",
                                "REVIEWS_OFF",
                                "AUTOMATIC_REVIEWS_OFF",
                                "NO_MODEL",
                                "UNOFFERED_CAPABILITIES",
                                "UNCAPTURABLE_READS",
                                "DELIVERY_PAUSED",
                                "FEEDBACK_OFF",
                                "NOTHING_IN_SCOPE");
            }
        }
    }

    private static List<String> problemCodes(JsonNode health) {
        return health.path("problems")
                .valueStream()
                .map(problem -> problem.path("code").asString())
                .toList();
    }

    private UUID waiting(Scenario scenario, Instant since) {
        var review = data.result(scenario, ResultOutcome.MET, since, ReviewStatus.QUEUED);
        availableAt(data.activeJob(review, "QUEUED", null), since);
        return review.getReviewId();
    }

    private void finished(Scenario scenario, long elapsedSeconds) {
        Instant at = now.minusSeconds(60);
        Instant since = at.minusSeconds(elapsedSeconds);
        var review = data.result(scenario, ResultOutcome.MET, since, at);
        data.job(review);
    }

    private void availableAt(UUID job, Instant at) {
        jdbc.sql("UPDATE agent_run SET available_at=:at WHERE id=(SELECT run_id FROM review_job WHERE" + " id=:job)")
                .param("at", Timestamp.from(at))
                .param("job", job)
                .update();
    }

    private static void assertWindow(JsonNode timing, int days) {
        var from = Instant.parse(timing.path("from").asString());
        var to = Instant.parse(timing.path("to").asString());
        assertThat(Duration.between(from, to)).isEqualTo(Duration.ofDays(days));
    }

    private void assertRefused(String name, String arguments) {
        assertThat(response(call(name, arguments))
                        .path("result")
                        .path("isError")
                        .asBoolean())
                .isTrue();
    }

    private JsonNode result(String name, String arguments) {
        JsonNode result = response(call(name, arguments)).path("result");
        assertThat(result.path("isError").asBoolean(true)).isFalse();
        return result.path("structuredContent");
    }

    private static String call(String name, String arguments) {
        return """
            {"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": "%s", "arguments": %s}}
            """.formatted(name, arguments);
    }

    private JsonNode response(String body) {
        return Objects.requireNonNull(
                flow.callTool(accessToken, local.workspace().getWorkspaceSlug(), body)
                        .expectStatus()
                        .isOk()
                        .expectBody(JsonNode.class)
                        .returnResult()
                        .getResponseBody());
    }
}
