package de.tum.cit.aet.hephaestus.practices.practice.mcp;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.mcp.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.ai.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.review.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.runtime.RunCallFixtures;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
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
    private static final String CHECK = "get_review_check";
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
        var running =
                data.check(data.onOtherWork(local), CheckOutcome.MET, now.minusSeconds(700), ReviewStatus.RUNNING);
        data.run(running.getWorkspaceId(), running.getReviewId(), now.minusSeconds(700), now.minusSeconds(690), null);
        finished(data.onOtherWork(local), 60);
        var foreign = data.inAnotherWorkspace(local);
        waiting(foreign, since.minusSeconds(300));
        finished(data.onOtherWork(foreign), 300);

        JsonNode queue = check(QUEUE, "{}");
        assertThat(queue.propertyNames())
                .containsExactlyInAnyOrder(
                        "asOf",
                        "running",
                        "waiting",
                        "oldestWaitingSince",
                        "head",
                        "finishedLastHour",
                        "finishedLastDay",
                        "finishedPerHourLastDay");
        assertThat(queue.path("running").asLong()).isOne();
        assertThat(queue.path("waiting").asLong()).isOne();
        assertThat(queue.path("oldestWaitingSince").asString()).isEqualTo(since.toString());
        assertThat(queue.path("finishedLastHour").asLong()).isOne();
        assertThat(queue.path("finishedLastDay").asLong()).isOne();
        assertThat(queue.path("finishedPerHourLastDay").asDouble()).isEqualTo(1 / 24.0);
        JsonNode head = queue.path("head");
        assertThat(head.size()).isEqualTo(2);
        JsonNode first = head.path(0);
        assertThat(first.path("reviewId").asString()).isEqualTo(waiting.toString());
        assertThat(first.path("status").asString()).isEqualTo("QUEUED");
        assertThat(first.path("since").asString()).isEqualTo(since.toString());
        assertThat(first.path("item").path("id").asString())
                .isEqualTo(Long.toString(local.item().getId()));
        for (JsonNode row : head) {
            assertThat(row.propertyNames())
                    .containsExactlyInAnyOrder("jobId", "reviewId", "status", "item", "since", "progress");
            var reference = row.path("item").path("reference");
            assertThat(reference.propertyNames()).containsExactly("availability");
            assertThat(reference.path("availability").asString()).isEqualTo("UNAVAILABLE");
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

        JsonNode timing = check(TIMING, "{}");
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
        assertThat(timing.path("finishedShares").path("runUnsplit").asDouble()).isOne();
        assertThat(timing.path("waitingLong").asLong()).isOne();
        assertThat(timing.path("finishedAfterMerge").asLong()).isZero();
        assertThat(timing.has("read")).isFalse();
        assertThat(timing.has("feedbackWithheldAsMerged")).isFalse();
    }

    @Test
    void shouldSupportOnlyTheThreeTimingWindows() {
        for (int days : List.of(7, 30, 90)) {
            assertWindow(check(TIMING, "{\"days\":" + days + "}"), days);
        }
        for (String arguments : List.of("{\"days\":0}", "{\"days\":14}", "{\"days\":7.5}", "{\"allTime\":true}")) {
            assertRefused(TIMING, arguments);
        }
    }

    private Scenario readableWork() {
        var scenario = pulls.of(local);
        jdbc.sql(
                        "UPDATE github.connected_repository SET repository_visibility_confirmed_at=now(), public_check_at=now(), "
                                + WITH_CURRENT_ACCESS + " WHERE workspace_id=:ws")
                .param("ws", scenario.workspace().getId())
                .update();
        return scenario;
    }

    private UUID feedback(ReviewCheck finding, String destination, boolean open, String words) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,delivered_at)
            SELECT :id,workspace_id,review_id,item_id,item_kind,about_account_id,:destination,'DELIVERED',:words,recorded_at,recorded_at
              FROM review_check WHERE workspace_id=:ws AND id=:check
            """)
                .param("id", id)
                .param("destination", destination)
                .param(
                        "words",
                        destination.equals("CONVERSATION")
                                ? "PRIVATE_CONVERSATION"
                                : "The changed branch needs a guard.")
                .param("ws", finding.getWorkspaceId())
                .param("check", finding.getId())
                .update();
        bind(finding, id, 0);
        answer(finding.getWorkspaceId(), id, open, words, now);
        return id;
    }

    private void bind(ReviewCheck finding, UUID id, int position) {
        jdbc.sql("""
            INSERT INTO text_source(id,workspace_id,feedback_id,check_id,problem_id,person_account_id,ordinal)
            SELECT gen_random_uuid(),workspace_id,:feedback,check_id,problem_id,:person,:position FROM finding
            WHERE workspace_id=:ws AND check_id=:check AND seen
            """)
                .param("ws", finding.getWorkspaceId())
                .param("feedback", id)
                .param("position", position)
                .param("person", finding.getAboutAccountId())
                .param("check", finding.getId())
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

    /** The record that the capture of the check's review names everyone whose words it copied, here nobody. */
    private void recordCopies(ReviewCheck finding) {
        data.recordCustody(finding, new HistoryCustody(true, false, List.of(), List.of(), List.of()));
    }

    @Test
    void shouldFollowADisagreementToTheProblemAndItsQuoteAndLoseAccessWithTheRepository() {
        var work = readableWork();
        var finding = data.operationalCheck(work, CheckOutcome.NOT_MET, now);
        long ws = finding.getWorkspaceId();
        recordCopies(finding);
        var call = RunCallFixtures.answered(ws, finding.getReviewId(), "judge");
        var shared = feedback(finding, "ON_WORK", true, "This branch already handles the change.");
        var hidden = feedback(finding, "CONVERSATION", true, "PRIVATE_CONVERSATION");
        String filter = "\"signal\":\"DISAGREE\",\"practiceSlug\":\"%s\""
                .formatted(work.practice().getSlug());
        var matches = check(LIST, "{" + filter + "}");
        var counts = check(LIST, "{" + filter + ",\"daily\":true}");
        assertThat(matches.path("reviews").size()).isOne();
        assertThat(counts.path("days").path(0).path("feedback").asLong()).isOne();
        var row = matches.path("reviews").path(0);
        assertThat(row.path("feedbackId").asString()).isEqualTo(shared.toString());
        String piece =
                "{\"feedbackId\":\"%s\"}".formatted(row.path("feedbackId").asString());
        var feedback = check(FEEDBACK, piece);
        assertThat(feedback.path("response").path("comment").asString())
                .isEqualTo("This branch already handles the change.");
        var link = feedback.path("basis").path(0);
        String details = "{\"checkId\":\"%s\"}".formatted(link.path("checkId").asString());
        var detail = check(CHECK, details);
        var problem = detail.path("problems").path(0);
        assertThat(problem.path("id")).isEqualTo(link.path("problemId"));
        assertThat(problem.path("citations").path(0).path("quote").asString()).isEqualTo("changed();");
        assertThat(List.of(matches, counts, feedback, detail).toString())
                .doesNotContain("PRIVATE_CONVERSATION", hidden.toString());
        assertRefused(FEEDBACK, "{\"feedbackId\":\"%s\"}".formatted(hidden));
        String step = "{\"reviewId\":\"%s\",\"callId\":\"%s\"}".formatted(finding.getReviewId(), call);
        assertThat(check(CALL, step).path("id").asString()).isEqualTo(call.toString());

        jdbc.sql(
                        "UPDATE github.connected_repository SET repository_visibility_confirmed_at=NULL,public_check_at=NULL WHERE workspace_id=:ws")
                .param("ws", ws)
                .update();
        assertRefused(FEEDBACK, piece);
        assertRefused(CHECK, details);
        assertRefused(CALL, step);
        assertThat(check(LIST, "{\"reviewId\":\"%s\"}".formatted(finding.getReviewId()))
                        .path("reviews")
                        .isEmpty())
                .isTrue();
        assertThat(check(LIST, "{" + filter + "}").path("reviews").isEmpty()).isTrue();
        assertThat(check(LIST, "{" + filter + ",\"daily\":true}").path("days").isEmpty())
                .isTrue();
    }

    @Test
    void shouldRestartALargeFeedbackReadWhenTheAnswerChanges() {
        var finding = data.operationalCheck(readableWork(), CheckOutcome.NOT_MET, now);
        recordCopies(finding);
        long ws = finding.getWorkspaceId();
        var shared = feedback(finding, "ON_WORK", true, "The guard is already present.");
        jdbc.sql("UPDATE feedback SET body=repeat('a',20000) WHERE workspace_id=:ws AND id=:id")
                .param("ws", ws)
                .param("id", shared)
                .update();
        var request = "{\"feedbackId\":\"%s\"}".formatted(shared);
        var cursor = check(FEEDBACK, request).path("nextCursor").asString();
        var next = "{\"feedbackId\":\"%s\",\"cursor\":\"%s\"}".formatted(shared, cursor);
        assertThat(check(FEEDBACK, next).path("json").asString()).isNotEmpty();

        answer(ws, shared, true, "The guard covers only the first branch.", now.plusSeconds(1));
        assertRefused(FEEDBACK, next);
        assertThat(check(FEEDBACK, request).path("nextCursor").asString()).isNotEqualTo(cursor);
    }

    @Test
    void shouldCheckWorkOutsideTheFilterBeforeCountingAnAnswer() {
        var finding = data.operationalCheck(readableWork(), CheckOutcome.NOT_MET, now);
        recordCopies(finding);
        var shared = feedback(finding, "ON_WORK", true, "This guard is already present.");
        var filter = "\"signal\":\"DISAGREE\",\"reviewId\":\"%s\"".formatted(finding.getReviewId());
        assertThat(check(LIST, "{" + filter + "}").path("reviews").size()).isOne();
        // Another pull request in this workspace has no repository that can confirm access.
        bind(data.operationalCheck(local, CheckOutcome.NOT_MET, now), shared, 1);
        assertRefused(FEEDBACK, "{\"feedbackId\":\"%s\"}".formatted(shared));
        assertThat(check(LIST, "{" + filter + "}").path("reviews").isEmpty()).isTrue();
        assertThat(check(LIST, "{" + filter + ",\"daily\":true}").path("days").isEmpty())
                .isTrue();
    }

    @Test
    void shouldWithholdTheAnswerFromTheSearchWhenItsEvidenceIsNoLongerReadable() {
        var finding = data.operationalCheck(readableWork(), CheckOutcome.NOT_MET, now);
        recordCopies(finding);
        var shared = feedback(finding, "ON_WORK", true, "This guard is already present.");
        var request = "{\"feedbackId\":\"%s\"}".formatted(shared);
        assertThat(check(FEEDBACK, request).path("response").isObject()).isTrue();
        assertThat(check(LIST, "{\"signal\":\"DISAGREE\"}").path("reviews").size())
                .isOne();
        jdbc.sql("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=:person")
                .param("person", finding.getAboutAccountId())
                .update();
        assertThat(check(FEEDBACK, request).path("response").isNull()).isTrue();
        assertThat(check(LIST, "{\"signal\":\"DISAGREE\"}").path("reviews").isEmpty())
                .isTrue();
        assertThat(check(LIST, "{\"daily\":true,\"signal\":\"ANSWERED\"}")
                        .path("days")
                        .isEmpty())
                .isTrue();
    }

    @Test
    void shouldKeepClosedAndForeignAnswersOutOfDetailsListsAndCounts() {
        var finding = data.operationalCheck(readableWork(), CheckOutcome.NOT_MET, now);
        recordCopies(finding);
        var closed = feedback(finding, "PRACTICE_PAGE", true, "OLDER");
        var cleared = feedback(finding, "ON_WORK", true, "CLEARED");
        String request = "{\"feedbackId\":\"%s\"}".formatted(closed);
        assertThat(check(FEEDBACK, request).path("response").path("comment").asString())
                .isEqualTo("OLDER");
        assertThat(check(LIST, "{\"signal\":\"ANSWERED\"}").path("reviews").values())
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
        var foreign = data.operationalCheck(data.inAnotherWorkspace(local), CheckOutcome.NOT_MET, now);
        var other = feedback(foreign, "ON_WORK", true, "FOREIGN");
        assertRefused(CHECK, "{\"checkId\":\"%s\"}".formatted(foreign.getId()));
        assertRefused(FEEDBACK, "{\"feedbackId\":\"%s\"}".formatted(other));
        var detail = check(FEEDBACK, request);
        assertThat(detail.path("response").isNull()).isTrue();
        assertThat(detail.toString()).doesNotContain("CLOSED_EDIT", "OLDER");
        for (String signal : List.of("UNHELPFUL", "ANSWERED", "DISAGREE")) {
            assertThat(check(LIST, "{\"signal\":\"%s\"}".formatted(signal))
                            .path("reviews")
                            .isEmpty())
                    .isTrue();
            assertThat(check(LIST, "{\"daily\":true,\"signal\":\"%s\"}".formatted(signal))
                            .path("days")
                            .isEmpty())
                    .isTrue();
        }
        assertRefused(LIST, "{\"daily\":true,\"personId\":\"1\"}");
    }

    @Test
    void shouldMatchTheRequestedPracticeEvenWhenItProducedNoCheck() {
        var work = readableWork();
        var finding = data.operationalCheck(work, CheckOutcome.NOT_MET, now);
        data.mark(finding, CheckMarkKind.INCORRECT, McpAuthorizationFlow.accountId(signedInCookie));
        data.withheldAtCreation(work, finding);
        var attempts = check(LIST, "{\"signal\":\"ATTEMPT\",\"daily\":true}")
                .path("days")
                .path(0);
        assertThat(attempts.path("reviews").asLong()).isOne();
        assertThat(attempts.path("attempts").asLong()).isEqualTo(2);
        assertThat(attempts.path("checks").asLong()).isOne();
        var held = check(LIST, "{\"signal\":\"NO_CHECK\"}").path("reviews").path(0);
        assertThat(held.path("itemState").asString()).isEqualTo("WITHHELD");
        String slug = held.path("practiceSlug").asString();
        assertThat(check(LIST, "{\"signal\":\"NO_CHECK\",\"practiceSlug\":\"%s\"}".formatted(slug))
                        .path("reviews")
                        .size())
                .isOne();
        assertThat(check(LIST, "{\"signal\":\"INCORRECT\",\"practiceSlug\":\"%s\"}".formatted(slug))
                        .path("reviews")
                        .isEmpty())
                .isTrue();
        var marked = check(LIST, "{\"signal\":\"INCORRECT\"}").path("reviews").path(0);
        assertThat(marked.path("checkId").asString()).isEqualTo(finding.getId().toString());
        String version = marked.path("practiceVersionId").asString();
        String selected = "\"practiceVersionId\":\"%s\",\"signal\":\"NOT_MET\"".formatted(version);
        assertThat(check(LIST, "{%s,\"daily\":true,\"from\":\"%s\"}".formatted(selected, now))
                        .path("days")
                        .path(0)
                        .path("checks")
                        .asLong())
                .isOne();
        assertThat(check(LIST, "{%s,\"to\":\"%s\"}".formatted(selected, now))
                        .path("reviews")
                        .isEmpty())
                .isTrue();
    }

    @Test
    void shouldNotReportAnEarlierResultAsMissing() {
        var work = readableWork();
        var finding = data.operationalCheck(work, CheckOutcome.MET, now);
        data.withheldAtCreation(work, finding);
        assertThat(jdbc.sql("""
            UPDATE review_item SET reason='EARLIER_CHECK'
            WHERE workspace_id=:ws AND review_id=:review AND state='WITHHELD'
            """)
                        .param("ws", finding.getWorkspaceId())
                        .param("review", finding.getReviewId())
                        .update())
                .isOne();
        assertThat(check(LIST, "{\"signal\":\"NO_CHECK\"}").path("reviews").isEmpty())
                .isTrue();
        assertThat(check(LIST, "{\"signal\":\"ATTEMPT\"}").path("reviews").size())
                .isEqualTo(2);
    }

    @Test
    void shouldCountOneAttemptWhenTheWorkflowReturnsAResultForEachPerson() {
        var finding = data.operationalCheck(readableWork(), CheckOutcome.MET, now);
        var second = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO review_check(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,
                   revision,about_account_id,about_role,outcome,facts,recorded_at)
            SELECT :id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,
                   revision,:other,about_role,outcome,facts,recorded_at
              FROM review_check WHERE workspace_id=:ws AND id=:first
            """)
                .param("id", second)
                .param("other", McpAuthorizationFlow.accountId(signedInCookie))
                .param("ws", finding.getWorkspaceId())
                .param("first", finding.getId())
                .update();
        var rows = check(LIST, "{\"signal\":\"MET\"}").path("reviews");
        assertThat(rows.values())
                .extracting(row -> row.path("checkId").asString())
                .containsExactlyInAnyOrder(finding.getId().toString(), second.toString());
        var day =
                check(LIST, "{\"signal\":\"MET\",\"daily\":true}").path("days").path(0);
        assertThat(day.path("attempts").asLong()).isOne();
        assertThat(day.path("checks").asLong()).isEqualTo(2);
    }

    @Test
    void shouldNotCountAnUnlinkedHistoricalResultAsAnAttemptWithoutACheck() {
        var finding = data.operationalCheck(readableWork(), CheckOutcome.NOT_MET, now);
        // Old assignments could keep the checks but have no single check link.
        assertThat(jdbc.sql("""
            UPDATE review_item SET state='WITHHELD', reason='LEGACY_AMBIGUOUS_CHECKS'
            WHERE workspace_id=:ws AND review_id=:review AND practice_id=:practice AND item_id=:item
            """)
                        .param("ws", finding.getWorkspaceId())
                        .param("review", finding.getReviewId())
                        .param("practice", finding.getPracticeId())
                        .param("item", finding.getItemId())
                        .update())
                .isOne();
        assertThat(check(LIST, "{\"signal\":\"ATTEMPT\"}").path("reviews").size())
                .isOne();
        assertThat(check(LIST, "{\"signal\":\"NO_CHECK\"}").path("reviews").isEmpty())
                .isTrue();
    }

    @Test
    void shouldGiveTheCallsOfAReviewOnlyToAnAdminOfItsWorkspace() {
        var review = data.operationalCheck(readableWork(), CheckOutcome.MET, now);
        var call = RunCallFixtures.answered(review.getWorkspaceId(), review.getReviewId(), "judge");

        JsonNode list = check(CALLS, "{\"reviewId\":\"%s\"}".formatted(review.getReviewId()));
        JsonNode one = check(CALL, "{\"reviewId\":\"%s\",\"callId\":\"%s\"}".formatted(review.getReviewId(), call));

        assertThat(list.path("contentState").asString()).isEqualTo("SHOWN");
        assertThat(list.path("calls").path(0).path("id").asString()).isEqualTo(call.toString());
        assertThat(one.path("id").asString()).isEqualTo(call.toString());
        assertThat(one.path("phase").asString()).isEqualTo("judge");
        assertThat(one.path("contentState").asString())
                .as("the run keeps no text")
                .isEqualTo("HIDDEN");

        var foreign = data.operationalCheck(data.inAnotherWorkspace(local), CheckOutcome.MET, now);
        assertRefused(CALLS, "{\"reviewId\":\"%s\"}".formatted(foreign.getReviewId()));
        var foreignCall = RunCallFixtures.answered(foreign.getWorkspaceId(), foreign.getReviewId(), "judge");
        for (var asked : List.of(
                List.of(foreign.getReviewId(), foreignCall),
                List.of(foreign.getReviewId(), call),
                List.of(review.getReviewId(), foreignCall)))
            assertRefused(CALL, "{\"reviewId\":\"%s\",\"callId\":\"%s\"}".formatted(asked.getFirst(), asked.getLast()));
    }

    @Test
    void shouldGiveNoCallsOfAPersonalReview() {
        var review = data.check(data.onOtherWork(local), CheckOutcome.MET, now);
        var call = RunCallFixtures.answered(review.getWorkspaceId(), review.getReviewId(), "judge");

        JsonNode list = check(CALLS, "{\"reviewId\":\"%s\"}".formatted(review.getReviewId()));

        assertThat(list.path("contentState").asString()).isEqualTo("HIDDEN");
        assertThat(list.path("calls").isEmpty()).isTrue();
        assertRefused(CALL, "{\"reviewId\":\"%s\",\"callId\":\"%s\"}".formatted(review.getReviewId(), call));
    }

    @Test
    void shouldReportOnlyThisWorkspacesStallWithoutIdentifyingAnyone() {
        var foreign = data.inAnotherWorkspace(local);
        waiting(foreign, now.minusSeconds(7200));
        waiting(data.onOtherWork(foreign), now.minusSeconds(7100));
        assertThat(problemCodes(check(HEALTH, "{}"))).doesNotContain("QUEUE_STALLED");

        waiting(local, now.minusSeconds(2400));

        var health = check(HEALTH, "{}");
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
                .containsExactlyInAnyOrder("waiting", "oldestWaitSeconds", "finishedLastHour", "queueP90Seconds");
        assertThat(evidence.path("waiting").asLong()).isOne();
        assertThat(evidence.path("oldestWaitSeconds").asDouble()).isBetween(2400.0, 2500.0);
        assertThat(evidence.path("finishedLastHour").asLong()).isZero();
        assertThat(health.toString()).doesNotContain("\"accountId\"", "\"person\"", "\"personId\"");
    }

    @Test
    void shouldNameThePracticeThatAMissingReviewModelStops() {
        var noModel = check(HEALTH, "{}")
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

        for (String tool : List.of(QUEUE, TIMING, HEALTH, CHECK, FEEDBACK, LIST)) {
            String args = switch (tool) {
                case CHECK -> "{\"checkId\":\"%s\"}".formatted(UUID.randomUUID());
                case FEEDBACK -> "{\"feedbackId\":\"%s\"}".formatted(UUID.randomUUID());
                case LIST -> "{\"signal\":\"DISAGREE\"}";
                default -> "{}";
            };
            var refused = response(call(tool, args)).path("check");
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
            """).path("check").path("tools");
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
                                "RUN_STALLED",
                                "QUEUE_STALLED",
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
        var review = data.check(scenario, CheckOutcome.MET, since, ReviewStatus.QUEUED);
        data.run(review.getWorkspaceId(), review.getReviewId(), since, null, null);
        return review.getReviewId();
    }

    private void finished(Scenario scenario, long elapsedSeconds) {
        Instant at = now.minusSeconds(60);
        Instant since = at.minusSeconds(elapsedSeconds);
        var review = data.check(scenario, CheckOutcome.MET, since, at);
        data.run(review.getWorkspaceId(), review.getReviewId(), since, since, at);
    }

    private static void assertWindow(JsonNode timing, int days) {
        var from = Instant.parse(timing.path("from").asString());
        var to = Instant.parse(timing.path("to").asString());
        assertThat(Duration.between(from, to)).isEqualTo(Duration.ofDays(days));
    }

    private void assertRefused(String name, String arguments) {
        assertThat(response(call(name, arguments))
                        .path("check")
                        .path("isError")
                        .asBoolean())
                .isTrue();
    }

    private JsonNode check(String name, String arguments) {
        JsonNode check = response(call(name, arguments)).path("check");
        assertThat(check.path("isError").asBoolean(true)).isFalse();
        return check.path("structuredContent");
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
