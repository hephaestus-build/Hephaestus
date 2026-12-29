package de.tum.cit.aet.hephaestus.practices.practice.mcp;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.mcp.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.AfterReview;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepFixtures;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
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
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;

@TestPropertySource(properties = "hephaestus.auth.dev-login-enabled=true")
class McpInsightToolsIntegrationTest extends RealAuthIntegrationTest {

    private static final String QUEUE = "get_review_queue";
    private static final String TIMING = "get_review_timing";
    private static final String HEALTH = "get_review_health";
    private static final String CALLS = "list_review_calls";
    private static final String LIST = "list_reviews";
    private static final String RESULT = "get_review_result";
    private static final String FEEDBACK = "get_review_feedback";
    private static final String CALL = "get_review_call";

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
    void shouldReturnOnlyThisWorkspacesQueueFacts() {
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
                    .containsExactlyInAnyOrder(
                            "jobId", "reviewId", "status", "heldForBudget", "item", "since", "progress");
            assertThat(row.path("item").path("label").asString()).isNotBlank();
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

    private Scenario readableWork() {
        var scenario = pulls.of(local);
        jdbc.sql(
                        "UPDATE repository_to_monitor SET repository_visibility_confirmed_at=now(), public_observation_at=now(), "
                                + WITH_CURRENT_ACCESS + " WHERE workspace_id=:ws")
                .param("ws", scenario.workspace().getId())
                .update();
        return scenario;
    }

    private UUID feedback(Result finding, String destination, boolean open, String words) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,delivered_at)
            SELECT :id,workspace_id,review_id,item_id,item_kind,person_account_id,:destination,'DELIVERED',:words,recorded_at,recorded_at
              FROM result WHERE workspace_id=:ws AND id=:result
            """)
                .param("id", id)
                .param("destination", destination)
                .param(
                        "words",
                        destination.equals("CONVERSATION")
                                ? "PRIVATE_CONVERSATION"
                                : "The changed branch needs a guard.")
                .param("ws", finding.getWorkspaceId())
                .param("result", finding.getId())
                .update();
        bind(finding, id, 0);
        answer(finding.getWorkspaceId(), id, open, words, now);
        return id;
    }

    private void bind(Result finding, UUID id, int position) {
        jdbc.sql("""
            INSERT INTO text_source(id,workspace_id,feedback_id,result_id,problem_id,person_account_id,ordinal)
            SELECT gen_random_uuid(),workspace_id,:feedback,result_id,id,:person,:position FROM problem
            WHERE workspace_id=:ws AND result_id=:result
            """)
                .param("ws", finding.getWorkspaceId())
                .param("feedback", id)
                .param("position", position)
                .param("person", finding.getDeveloperId())
                .param("result", finding.getId())
                .update();
    }

    private void answer(long ws, UUID feedback, boolean open, String words, Instant at) {
        jdbc.sql("""
            INSERT INTO feedback_response(id,workspace_id,feedback_id,resolution,usefulness,comment,admins_may_read,created_at)
            VALUES(gen_random_uuid(),:ws,:feedback,'DISAGREE','UNHELPFUL',:words,:open,:at)
            """)
                .param("ws", ws)
                .param("feedback", feedback)
                .param("words", words)
                .param("open", open)
                .param("at", Timestamp.from(at))
                .update();
    }

    private UUID recordedJob(Result finding) {
        long ws = finding.getWorkspaceId();
        var job = data.job(finding);
        ReviewStepFixtures.copied(ws, job, "[]", "[]");
        jdbc.sql("""
            UPDATE review_item SET job_id=:job
            WHERE workspace_id=:ws AND review_id=:review AND practice_id=:practice AND item_id=:item
            """)
                .param("job", job)
                .param("ws", ws)
                .param("review", finding.getReviewId())
                .param("practice", finding.getPracticeId())
                .param("item", finding.getItemId())
                .update();
        return job;
    }

    @Test
    void shouldFollowADisagreementToTheProblemQuoteAndCallAndLoseAccessWithTheRepository() {
        var work = readableWork();
        var copyId = UUID.randomUUID();
        var finding = data.operationalResult(work, ResultOutcome.NOT_MET, now, now, copyId);
        long ws = finding.getWorkspaceId();
        var job = recordedJob(finding);
        var origin = ReviewStepFixtures.store(ws, job, "judge", ReviewStepView.State.SUCCEEDED, """
            {"asked":{"workflow":"review","practices":["%s"],"people":[]},
             "answer":[{"practice":"%s","outcome":"NOT_MET","problems":[{"evidence":[{"path":"src/Main.java","line":1,"quote":"changed();"}]}]}]}
            """.formatted(
                        work.practice().getSlug(), work.practice().getSlug()));
        var otherCopy = ReviewStepFixtures.store(ws, job, "later", ReviewStepView.State.SUCCEEDED, """
            {"asked":{"workflow":"review","practices":["%s"],"people":[]},"answer":"unrelated"}
            """.formatted(
                        work.practice().getSlug()));
        PostgreSQLTestContainer.ownerJdbc()
                .update("UPDATE review_step SET evidence_copy_id=? WHERE workspace_id=? AND id=?", copyId, ws, origin);
        jdbc.sql("""
            UPDATE problem SET citations=jsonb_set(citations,'{0,call}',to_jsonb(CAST(:origin AS text)))
            WHERE workspace_id=:ws AND result_id=:result
            """)
                .param("ws", ws)
                .param("origin", origin)
                .param("result", finding.getId())
                .update();
        var shared = feedback(finding, "ON_WORK", true, "This branch already handles the change.");
        var hidden = feedback(finding, "CONVERSATION", true, "PRIVATE_CONVERSATION");
        String filter = "\"signal\":\"DISAGREE\",\"practiceSlug\":\"%s\""
                .formatted(work.practice().getSlug());
        var matches = result(LIST, "{" + filter + "}");
        var counts = result(LIST, "{" + filter + ",\"daily\":true}");
        assertThat(matches.path("reviews").size()).isOne();
        assertThat(counts.path("days").path(0).path("feedback").asLong()).isOne();
        var row = matches.path("reviews").path(0);
        assertThat(row.path("feedbackId").asString()).isEqualTo(shared.toString());
        String piece =
                "{\"feedbackId\":\"%s\"}".formatted(row.path("feedbackId").asString());
        var feedback = result(FEEDBACK, piece);
        assertThat(feedback.path("response").path("comment").asString())
                .isEqualTo("This branch already handles the change.");
        var link = feedback.path("basis").path(0);
        String details = "{\"resultId\":\"%s\"}".formatted(link.path("resultId").asString());
        var detail = result(RESULT, details);
        var problem = detail.path("problems").path(0);
        assertThat(problem.path("id")).isEqualTo(link.path("problemId"));
        assertThat(problem.path("citations").path(0).path("quote").asString()).isEqualTo("changed();");
        var citation = detail.path("citationCalls").path(0);
        assertThat(citation.path("problemId")).isEqualTo(problem.path("id"));
        assertThat(citation.path("citationIndex").asInt()).isZero();
        assertThat(citation.path("callId").asString()).isEqualTo(origin.toString());
        String step = "{\"reviewId\":\"%s\",\"callId\":\"%s\"}"
                .formatted(
                        detail.path("reviewId").asString(),
                        citation.path("callId").asString());
        var call = result(CALL, step);
        assertThat(call.path("practiceSlugs").path(0).asString())
                .isEqualTo(work.practice().getSlug());
        assertThat(call.path("answer").path(0).path("outcome").asString()).isEqualTo("NOT_MET");
        assertThat(List.of(matches, counts, feedback, detail, call).toString())
                .doesNotContain("PRIVATE_CONVERSATION", hidden.toString());
        assertRefused(FEEDBACK, "{\"feedbackId\":\"%s\"}".formatted(hidden));
        jdbc.sql("""
            UPDATE problem SET citations=jsonb_set(citations,'{0,call}',to_jsonb(CAST(:origin AS text)))
            WHERE workspace_id=:ws AND result_id=:result
            """)
                .param("ws", ws)
                .param("origin", otherCopy)
                .param("result", finding.getId())
                .update();
        assertThat(result(RESULT, details).path("citationCalls").isEmpty()).isTrue();

        long reader = Objects.requireNonNull(finding.getDeveloperId());
        var readerKey = AfterReview.readerId(finding.getReviewId(), reader, AfterReview.Place.PAGE);
        PostgreSQLTestContainer.ownerJdbc().update("""
                    UPDATE review_step SET kind='AGENT', model='STRONG', reader_id=?, reader_key=?, evidence_copy_id=?,
                        content='{"asked":{"prompt":"Private practice page prompt"},"answer":{"nothing":true}}'::jsonb
                    WHERE workspace_id=? AND id=?
                    """, reader, readerKey, copyId, ws, otherCopy);
        var withPrivateCitation = result(RESULT, details);
        assertThat(withPrivateCitation.path("citationCalls").isEmpty())
                .as("private feedback call has no citation link")
                .isTrue();
        assertThat(withPrivateCitation.toString()).doesNotContain(otherCopy.toString());
        String privateStep = "{\"reviewId\":\"%s\",\"callId\":\"%s\"}".formatted(finding.getReviewId(), otherCopy);
        var privateCall = result(CALL, privateStep);
        assertThat(privateCall.path("contentState").asString()).isEqualTo("HIDDEN");
        assertThat(privateCall.toString()).doesNotContain("Private practice page prompt");

        jdbc.sql(
                        "UPDATE repository_to_monitor SET repository_visibility_confirmed_at=NULL,public_observation_at=NULL WHERE workspace_id=:ws")
                .param("ws", ws)
                .update();
        assertRefused(FEEDBACK, piece);
        assertRefused(RESULT, details);
        assertRefused(CALL, step);
        assertThat(result(LIST, "{\"reviewId\":\"%s\"}".formatted(finding.getReviewId()))
                        .path("reviews")
                        .isEmpty())
                .isTrue();
        assertThat(result(LIST, "{" + filter + "}").path("reviews").isEmpty()).isTrue();
        assertThat(result(LIST, "{" + filter + ",\"daily\":true}").path("days").isEmpty())
                .isTrue();
    }

    @Test
    void shouldRestartALargeFeedbackReadWhenTheAnswerChanges() {
        var finding = data.operationalResult(readableWork(), ResultOutcome.NOT_MET, now);
        recordedJob(finding);
        long ws = finding.getWorkspaceId();
        var shared = feedback(finding, "ON_WORK", true, "The guard is already present.");
        jdbc.sql("UPDATE feedback SET body=repeat('a',20000) WHERE workspace_id=:ws AND id=:id")
                .param("ws", ws)
                .param("id", shared)
                .update();
        var request = "{\"feedbackId\":\"%s\"}".formatted(shared);
        var cursor = result(FEEDBACK, request).path("nextCursor").asString();
        var next = "{\"feedbackId\":\"%s\",\"cursor\":\"%s\"}".formatted(shared, cursor);
        assertThat(result(FEEDBACK, next).path("json").asString()).isNotEmpty();

        answer(ws, shared, true, "The guard covers only the first branch.", now.plusSeconds(1));
        assertRefused(FEEDBACK, next);
        assertThat(result(FEEDBACK, request).path("nextCursor").asString()).isNotEqualTo(cursor);
    }

    @Test
    void shouldCheckWorkOutsideTheFilterBeforeCountingAnAnswer() {
        var finding = data.operationalResult(readableWork(), ResultOutcome.NOT_MET, now);
        recordedJob(finding);
        var shared = feedback(finding, "ON_WORK", true, "This guard is already present.");
        var filter = "\"signal\":\"DISAGREE\",\"reviewId\":\"%s\"".formatted(finding.getReviewId());
        assertThat(result(LIST, "{" + filter + "}").path("reviews").size()).isOne();
        // Another pull request in this workspace has no repository that can confirm access.
        bind(data.operationalResult(local, ResultOutcome.NOT_MET, now), shared, 1);
        assertRefused(FEEDBACK, "{\"feedbackId\":\"%s\"}".formatted(shared));
        assertThat(result(LIST, "{" + filter + "}").path("reviews").isEmpty()).isTrue();
        assertThat(result(LIST, "{" + filter + ",\"daily\":true}").path("days").isEmpty())
                .isTrue();
    }

    @Test
    void shouldWithholdTheAnswerFromTheSearchWhenItsEvidenceIsNoLongerReadable() {
        var finding = data.operationalResult(readableWork(), ResultOutcome.NOT_MET, now);
        recordedJob(finding);
        var shared = feedback(finding, "ON_WORK", true, "This guard is already present.");
        var request = "{\"feedbackId\":\"%s\"}".formatted(shared);
        assertThat(result(FEEDBACK, request).path("response").isObject()).isTrue();
        assertThat(result(LIST, "{\"signal\":\"DISAGREE\"}").path("reviews").size())
                .isOne();
        jdbc.sql("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=:person")
                .param("person", finding.getDeveloperId())
                .update();
        assertThat(result(FEEDBACK, request).path("response").isNull()).isTrue();
        assertThat(result(LIST, "{\"signal\":\"DISAGREE\"}").path("reviews").isEmpty())
                .isTrue();
        assertThat(result(LIST, "{\"daily\":true,\"signal\":\"ANSWERED\"}")
                        .path("days")
                        .isEmpty())
                .isTrue();
    }

    @Test
    void shouldKeepClosedAndForeignAnswersOutOfDetailsListsAndCounts() {
        var finding = data.operationalResult(readableWork(), ResultOutcome.NOT_MET, now);
        recordedJob(finding);
        var closed = feedback(finding, "PRACTICE_PAGE", true, "OLDER");
        var cleared = feedback(finding, "ON_WORK", true, "CLEARED");
        String request = "{\"feedbackId\":\"%s\"}".formatted(closed);
        assertThat(result(FEEDBACK, request).path("response").path("comment").asString())
                .isEqualTo("OLDER");
        assertThat(result(LIST, "{\"signal\":\"ANSWERED\"}").path("reviews").values())
                .extracting(row -> row.path("feedbackId").asString())
                .containsExactlyInAnyOrder(closed.toString(), cleared.toString());

        answer(finding.getWorkspaceId(), closed, false, "CLOSED_EDIT", now.plusSeconds(1));
        jdbc.sql("""
                INSERT INTO feedback_response(id,workspace_id,feedback_id,admins_may_read,created_at)
                VALUES(gen_random_uuid(),:ws,:feedback,true,:at)
                """)
                .param("ws", finding.getWorkspaceId())
                .param("feedback", cleared)
                .param("at", Timestamp.from(now.plusSeconds(1)))
                .update();
        var foreign = data.operationalResult(data.inAnotherWorkspace(local), ResultOutcome.NOT_MET, now);
        var other = feedback(foreign, "ON_WORK", true, "FOREIGN");
        assertRefused(RESULT, "{\"resultId\":\"%s\"}".formatted(foreign.getId()));
        assertRefused(FEEDBACK, "{\"feedbackId\":\"%s\"}".formatted(other));
        var detail = result(FEEDBACK, request);
        assertThat(detail.path("response").isNull()).isTrue();
        assertThat(detail.toString()).doesNotContain("CLOSED_EDIT", "OLDER");
        for (String signal : List.of("UNHELPFUL", "ANSWERED", "DISAGREE")) {
            assertThat(result(LIST, "{\"signal\":\"%s\"}".formatted(signal))
                            .path("reviews")
                            .isEmpty())
                    .isTrue();
            assertThat(result(LIST, "{\"daily\":true,\"signal\":\"%s\"}".formatted(signal))
                            .path("days")
                            .isEmpty())
                    .isTrue();
        }
        assertRefused(LIST, "{\"daily\":true,\"personId\":\"1\"}");
    }

    @Test
    void shouldMatchTheRequestedPracticeEvenWhenItProducedNoResult() {
        var work = readableWork();
        var finding = data.operationalResult(work, ResultOutcome.NOT_MET, now);
        data.mark(finding, ResultMarkKind.INCORRECT, McpAuthorizationFlow.accountId(signedInCookie));
        data.withheldAtCreation(work, finding);
        var attempts = result(LIST, "{\"signal\":\"ATTEMPT\",\"daily\":true}")
                .path("days")
                .path(0);
        assertThat(attempts.path("reviews").asLong()).isOne();
        assertThat(attempts.path("attempts").asLong()).isEqualTo(2);
        assertThat(attempts.path("results").asLong()).isOne();
        var held = result(LIST, "{\"signal\":\"NO_RESULT\"}").path("reviews").path(0);
        assertThat(held.path("itemState").asString()).isEqualTo("WITHHELD");
        String slug = held.path("practiceSlug").asString();
        assertThat(result(LIST, "{\"signal\":\"NO_RESULT\",\"practiceSlug\":\"%s\"}".formatted(slug))
                        .path("reviews")
                        .size())
                .isOne();
        assertThat(result(LIST, "{\"signal\":\"INCORRECT\",\"practiceSlug\":\"%s\"}".formatted(slug))
                        .path("reviews")
                        .isEmpty())
                .isTrue();
        var marked = result(LIST, "{\"signal\":\"INCORRECT\"}").path("reviews").path(0);
        assertThat(marked.path("resultId").asString()).isEqualTo(finding.getId().toString());
        String version = marked.path("practiceVersionId").asString();
        String selected = "\"practiceVersionId\":\"%s\",\"signal\":\"NOT_MET\"".formatted(version);
        assertThat(result(LIST, "{%s,\"daily\":true,\"from\":\"%s\"}".formatted(selected, now))
                        .path("days")
                        .path(0)
                        .path("results")
                        .asLong())
                .isOne();
        assertThat(result(LIST, "{%s,\"to\":\"%s\"}".formatted(selected, now))
                        .path("reviews")
                        .isEmpty())
                .isTrue();
        assertThat(result(RESULT, "{\"resultId\":\"%s\"}".formatted(finding.getId()))
                        .path("citationCalls")
                        .isEmpty())
                .isTrue();
    }

    @Test
    void shouldNotReportAnEarlierResultAsMissing() {
        var work = readableWork();
        var finding = data.operationalResult(work, ResultOutcome.MET, now);
        data.withheldAtCreation(work, finding);
        assertThat(jdbc.sql("""
            UPDATE review_item SET reason='EARLIER_RESULT'
            WHERE workspace_id=:ws AND review_id=:review AND state='WITHHELD'
            """)
                        .param("ws", finding.getWorkspaceId())
                        .param("review", finding.getReviewId())
                        .update())
                .isOne();
        assertThat(result(LIST, "{\"signal\":\"NO_RESULT\"}").path("reviews").isEmpty())
                .isTrue();
        assertThat(result(LIST, "{\"signal\":\"ATTEMPT\"}").path("reviews").size())
                .isEqualTo(2);
    }

    @Test
    void shouldCountOneAttemptWhenTheWorkflowReturnsAResultForEachPerson() {
        var finding = data.operationalResult(readableWork(), ResultOutcome.MET, now);
        var second = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO result(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,item_path,
                   item_version,person_account_id,outcome,evidence,facts,recorded_at)
            SELECT :id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,item_path,
                   item_version,:other,outcome,evidence,facts,recorded_at
              FROM result WHERE workspace_id=:ws AND id=:first
            """)
                .param("id", second)
                .param("other", McpAuthorizationFlow.accountId(signedInCookie))
                .param("ws", finding.getWorkspaceId())
                .param("first", finding.getId())
                .update();
        var rows = result(LIST, "{\"signal\":\"MET\"}").path("reviews");
        assertThat(rows.values())
                .extracting(row -> row.path("resultId").asString())
                .containsExactlyInAnyOrder(finding.getId().toString(), second.toString());
        var day =
                result(LIST, "{\"signal\":\"MET\",\"daily\":true}").path("days").path(0);
        assertThat(day.path("attempts").asLong()).isOne();
        assertThat(day.path("results").asLong()).isEqualTo(2);
    }

    @Test
    void shouldNotCountAnUnlinkedHistoricalResultAsAnAttemptWithoutAResult() {
        var finding = data.operationalResult(readableWork(), ResultOutcome.NOT_MET, now);
        // Old assignments could keep the results but have no single result link.
        assertThat(jdbc.sql("""
            UPDATE review_item SET state='WITHHELD', reason='LEGACY_AMBIGUOUS_RESULTS'
            WHERE workspace_id=:ws AND review_id=:review AND practice_id=:practice AND item_id=:item
            """)
                        .param("ws", finding.getWorkspaceId())
                        .param("review", finding.getReviewId())
                        .param("practice", finding.getPracticeId())
                        .param("item", finding.getItemId())
                        .update())
                .isOne();
        assertThat(result(LIST, "{\"signal\":\"ATTEMPT\"}").path("reviews").size())
                .isOne();
        assertThat(result(LIST, "{\"signal\":\"NO_RESULT\"}").path("reviews").isEmpty())
                .isTrue();
    }

    @Test
    void shouldOpenACallWrittenByTheWorkflowJournal(
            @Autowired ReviewAdmissionData admissions, @Autowired ApplicationContext context) {
        var work = readableWork();
        var pending =
                admissions.onCloudModel(admissions.about(work, work.account().getId(), ReviewAudience.OPERATIONAL));
        var slug = work.practice().getSlug();
        var id = ReviewStepFixtures.workflow(context, pending.jobId(), slug);
        var call = result(
                CALL,
                "{\"reviewId\":\"%s\",\"callId\":\"%s\"}"
                        .formatted(pending.review().getId(), id));
        assertThat(call.path("id").asString()).isEqualTo(id.toString());
        assertThat(call.path("practiceSlugs").path(0).asString()).isEqualTo(slug);
        assertThat(call.path("asked").path("practices").path(0).asString()).isEqualTo(slug);
        assertThat(call.path("answer").path(0).path("practice").asString()).isEqualTo(slug);
    }

    @Test
    void shouldOmitOnlyTheFailedCallsWhenAccessToTheWorkEnds(@Autowired ReviewAdmissionData admissions) {
        var work = readableWork();
        var pending = admissions.about(work, work.account().getId(), ReviewAudience.OPERATIONAL);
        long workspace = Objects.requireNonNull(local.workspace().getId());
        ReviewStepFixtures.copied(workspace, pending.jobId(), "[]", "[]");
        var step = ReviewStepFixtures.store(workspace, pending.jobId(), "review", ReviewStepView.State.FAILED, """
                {"failure":{"message":"The call failed.","at":"workflow.ts:2:1"}}
                """);
        var reviewId = pending.review().getId();
        PostgreSQLTestContainer.ownerJdbc().update("""
            UPDATE review_item SET failed_step_id=?,state='WITHHELD',reason='MODEL_UNAVAILABLE',attempted_at=now()
            WHERE workspace_id=? AND review_id=?
            """, step, workspace, reviewId);
        String query = "{\"reviewId\":\"%s\"}".formatted(reviewId);
        var visible = result("get_review", query).at("/practices/0/failures/steps/0");
        assertThat(visible.path("id").asString()).isEqualTo(step.toString());
        assertThat(visible.path("message").asString()).isEqualTo("The call failed.");
        assertThat(visible.path("at").asString()).isEqualTo("workflow.ts:2:1");

        jdbc.sql(
                        "UPDATE repository_to_monitor SET repository_visibility_confirmed_at=NULL,public_observation_at=NULL WHERE workspace_id=:ws")
                .param("ws", workspace)
                .update();
        var hidden = result("get_review", query).at("/practices/0");
        assertThat(hidden.has("status")).isTrue();
        assertThat(hidden.has("failures")).isFalse();
    }

    @Test
    void shouldGiveTheStepsOfAReviewAndWhatOneStepGaveBack() {
        String words = "SENTINEL_WORDS_OF_THE_WORK";
        var review = data.operationalResult(readableWork(), ResultOutcome.MET, now);
        long workspace = Objects.requireNonNull(local.workspace().getId());
        var job = data.job(review);
        ReviewStepFixtures.copied(workspace, job, "[]", "[]");
        ReviewStepFixtures.store(workspace, job, "read", ReviewStepView.State.SUCCEEDED, null);
        var step = ReviewStepFixtures.store(
                workspace,
                job,
                "judge",
                ReviewStepView.State.SUCCEEDED,
                "{\"label\":\"Judge\",\"answer\":\"%s\"}".formatted(words));

        JsonNode list = result(CALLS, "{\"reviewId\":\"%s\"}".formatted(review.getReviewId()));
        JsonNode one = result(CALL, "{\"reviewId\":\"%s\",\"callId\":\"%s\"}".formatted(review.getReviewId(), step));

        assertThat(list.path("contentState").asString()).isEqualTo("SHOWN");
        assertThat(list.path("calls").path(1).path("id").asString()).isEqualTo(step.toString());
        assertThat(list.toString()).doesNotContain(words);
        assertThat(one.path("id").asString()).isEqualTo(step.toString());
        assertThat(one.path("contentState").asString()).isEqualTo("KEPT");
        assertThat(one.path("answer").asString()).isEqualTo(words);

        var foreign = data.operationalResult(data.inAnotherWorkspace(local), ResultOutcome.MET, now);
        assertRefused(CALLS, "{\"reviewId\":\"%s\"}".formatted(foreign.getReviewId()));
        var foreignStep = ReviewStepFixtures.store(
                foreign.getWorkspaceId(), data.job(foreign), "read", ReviewStepView.State.SUCCEEDED, null);
        for (var asked : List.of(
                List.of(foreign.getReviewId(), foreignStep),
                List.of(foreign.getReviewId(), step),
                List.of(review.getReviewId(), foreignStep)))
            assertRefused(CALL, "{\"reviewId\":\"%s\",\"callId\":\"%s\"}".formatted(asked.getFirst(), asked.getLast()));
    }

    @Test
    void shouldGiveNoStepsOfAPersonalReview() {
        var review = data.result(data.onOtherWork(local), ResultOutcome.MET, now);
        var step = ReviewStepFixtures.store(
                review.getWorkspaceId(), data.job(review), "read", ReviewStepView.State.SUCCEEDED, null);

        JsonNode list = result(CALLS, "{\"reviewId\":\"%s\"}".formatted(review.getReviewId()));

        assertThat(list.path("contentState").asString()).isEqualTo("HIDDEN");
        assertThat(list.path("calls").isEmpty()).isTrue();
        assertRefused(CALL, "{\"reviewId\":\"%s\",\"callId\":\"%s\"}".formatted(review.getReviewId(), step));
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

        for (String tool : List.of(QUEUE, TIMING, HEALTH, RESULT, FEEDBACK, LIST)) {
            String args = switch (tool) {
                case RESULT -> "{\"resultId\":\"%s\"}".formatted(UUID.randomUUID());
                case FEEDBACK -> "{\"feedbackId\":\"%s\"}".formatted(UUID.randomUUID());
                case LIST -> "{\"signal\":\"DISAGREE\"}";
                default -> "{}";
            };
            var refused = response(call(tool, args)).path("result");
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
