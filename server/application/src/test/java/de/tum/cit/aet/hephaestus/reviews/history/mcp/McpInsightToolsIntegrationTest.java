package de.tum.cit.aet.hephaestus.reviews.history.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.clients.authorization.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Outcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BoardAnswerRows;
import de.tum.cit.aet.hephaestus.testconfig.RunCallFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class McpInsightToolsIntegrationTest extends AdminReviewTools {

    private static final String QUEUE = "get_review_queue";
    private static final String TIMING = "get_review_timing";
    private static final String HEALTH = "get_review_health";
    private static final String CALLS = "list_review_calls";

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

    @Test
    void shouldMatchTheRequestedPracticeEvenWhenItProducedNoCheck() {
        var work = readableWork();
        var answered = reviewed(work, Outcome.NOT_MET);
        var without = coversAgain(work, answered, "FAILED");

        var attempts = check(LIST, "{\"signal\":\"ATTEMPT\",\"daily\":true}")
                .path("days")
                .path(0);
        assertThat(attempts.path("reviews").asLong()).isEqualTo(2);
        assertThat(attempts.path("attempts").asLong()).isEqualTo(2);
        assertThat(attempts.path("checks").asLong()).isOne();
        String ofPractice = "\"practiceSlug\":\"%s\"".formatted(work.practice().key());
        var held = check(LIST, "{\"signal\":\"NO_CHECK\",%s}".formatted(ofPractice))
                .path("reviews");
        assertThat(held).singleElement().satisfies(row -> {
            assertThat(row.path("reviewId").asString())
                    .isEqualTo(without.getId().toString());
            assertThat(row.path("checkId").isNull()).isTrue();
        });
        String other = data.onOtherPractice(work).practice().key();
        assertThat(check(LIST, "{\"signal\":\"NO_CHECK\",\"practiceSlug\":\"%s\"}".formatted(other))
                        .path("reviews"))
                .isEmpty();
        assertThat(check(LIST, "{\"signal\":\"MET\",%s}".formatted(ofPractice)).path("reviews"))
                .isEmpty();
        var found = check(LIST, "{\"signal\":\"NOT_MET\",%s}".formatted(ofPractice))
                .path("reviews")
                .path(0);
        assertThat(found.path("checkId").asString())
                .isEqualTo(BoardAnswerRows.answerOf(answered.getId()).toString());
        String version = found.path("criterionVersionId").asString();
        String selected = "\"criterionVersionId\":\"%s\",\"signal\":\"NOT_MET\"".formatted(version);
        assertThat(check(LIST, "{%s,\"daily\":true,\"from\":\"%s\"}".formatted(selected, now))
                        .path("days")
                        .path(0)
                        .path("checks")
                        .asLong())
                .isOne();
        assertThat(check(LIST, "{%s,\"to\":\"%s\"}".formatted(selected, now)).path("reviews"))
                .isEmpty();
    }

    @Test
    void shouldNotReportACorrectionThatStandsAsMissing() {
        var work = readableWork();
        coversAgain(work, reviewed(work, Outcome.MET), "CORRECTION_STANDS");

        assertThat(check(LIST, "{\"signal\":\"NO_CHECK\"}").path("reviews")).isEmpty();
        assertThat(check(LIST, "{\"signal\":\"ATTEMPT\"}").path("reviews")).hasSize(2);
    }

    /** A later review of the work covers the question of the earlier one, and records why it has no answer of its own. */
    private Review coversAgain(Scenario work, Review earlier, String reason) {
        long person = Objects.requireNonNull(work.account().getId());
        var later = data.activeReview(
                work,
                person,
                ReviewStatus.RUNNING,
                now,
                null,
                ReviewKind.ITEM,
                ReviewVersionKind.ITEM_REVISION,
                ReviewAudience.OPERATIONAL);
        long ws = earlier.getWorkspaceId();
        WorkFixtures.inWorkspace(ws, () -> {
            jdbc.sql("""
                    INSERT INTO reviews.review_coverage(workspace_id,review_id,criterion_id,item_id,criterion_version_id,
                        workflow_version_id,item_version,complete)
                    SELECT workspace_id,:later,criterion_id,item_id,criterion_version_id,workflow_version_id,item_version,
                        complete
                    FROM reviews.review_coverage WHERE workspace_id=:ws AND review_id=:earlier
                    """)
                    .param("later", later.getId())
                    .param("ws", ws)
                    .param("earlier", earlier.getId())
                    .update();
            return jdbc.sql("""
                    INSERT INTO reviews.review_not_checked(workspace_id,review_id,criterion_id,item_id,reason,
                        corrected_check_id)
                    SELECT workspace_id,:later,criterion_id,item_id,:reason,
                        CASE WHEN :reason='CORRECTION_STANDS' THEN id END
                    FROM reviews.review_check WHERE workspace_id=:ws AND review_id=:earlier
                    """)
                    .param("later", later.getId())
                    .param("reason", reason)
                    .param("ws", ws)
                    .param("earlier", earlier.getId())
                    .update();
        });
        return later;
    }

    @Test
    void shouldCountOneAttemptWhenAQuestionHasAnAnswerForEachPerson() {
        var review = reviewed(readableWork(), Outcome.MET);
        var first = BoardAnswerRows.answerOf(review.getId());
        var second = UUID.randomUUID();
        WorkFixtures.inWorkspace(
                review.getWorkspaceId(),
                () -> jdbc.sql("""
                WITH answer AS (
                  INSERT INTO reviews.review_check(id,workspace_id,review_id,criterion_id,criterion_version_id,item_id,
                      item_version,answer_form,part_type,part_key,status,option_key,explanation,occurred_at,recorded_at)
                  SELECT :id,workspace_id,review_id,criterion_id,criterion_version_id,item_id,item_version,answer_form,
                      'comment','2',status,option_key,explanation,occurred_at,recorded_at
                  FROM reviews.review_check WHERE workspace_id=:ws AND id=:first RETURNING id,workspace_id),
                person AS (
                  INSERT INTO reviews.check_person(workspace_id,check_id,account_id)
                  SELECT workspace_id,id,:other FROM answer)
                INSERT INTO reviews.evidence(id,workspace_id,check_id,ordinal,kind,is_subject,item_id,version,part_type,
                    part_key,quote,quoted,connection_id)
                SELECT gen_random_uuid(),e.workspace_id,a.id,0,e.kind,e.is_subject,e.item_id,e.version,e.part_type,'2',
                    e.quote,e.quoted,e.connection_id
                FROM reviews.evidence e JOIN answer a ON a.workspace_id=e.workspace_id WHERE e.check_id=:first
                """)
                        .param("id", second)
                        .param("other", McpAuthorizationFlow.accountId(signedInCookie))
                        .param("ws", review.getWorkspaceId())
                        .param("first", first)
                        .update());

        var rows = check(LIST, "{\"signal\":\"MET\"}").path("reviews");
        assertThat(rows.values())
                .extracting(row -> row.path("checkId").asString())
                .containsExactlyInAnyOrder(first.toString(), second.toString());
        var day =
                check(LIST, "{\"signal\":\"MET\",\"daily\":true}").path("days").path(0);
        assertThat(day.path("attempts").asLong()).isOne();
        assertThat(day.path("checks").asLong()).isEqualTo(2);
    }

    @Test
    void shouldGiveADisputeWithoutTheWordsAndTheNameOfAPersonWhoChoseNoAi() {
        var review = reviewed(readableWork(), Outcome.NOT_MET);
        long ws = review.getWorkspaceId();
        long developer = Objects.requireNonNull(review.getRequestedById());
        data.disputeFinding(
                ws, BoardAnswerRows.findingVersionOf(review.getId()), developer, "The guard is already there.", now);
        WorkFixtures.inWorkspace(
                ws,
                () -> jdbc.sql("""
                UPDATE reviews.dispute SET decision='STANDS',decision_reason='The guard covers one branch.',
                    decided_by_id=:admin,decided_at=now() WHERE workspace_id=:ws
                """)
                        .param("admin", McpAuthorizationFlow.accountId(signedInCookie))
                        .param("ws", ws)
                        .update());
        String request = "{\"reviewId\":\"%s\"}".formatted(review.getId());
        var before = dispute(check(ANSWERS, request));
        assertThat(before.path("reason").asString()).isEqualTo("The guard is already there.");
        assertThat(before.path("author").asString()).isNotBlank();

        chooseNoAi(developer);
        var silent = dispute(check(ANSWERS, request));
        assertThat(silent.path("id")).isEqualTo(before.path("id"));
        assertThat(silent.path("about").asString()).isEqualTo("CLAIM");
        assertThat(silent.path("reason").isNull()).isTrue();
        assertThat(silent.path("author").isNull()).isTrue();
        assertThat(silent.path("decisionReason").asString()).isEqualTo("The guard covers one branch.");

        chooseNoAi(McpAuthorizationFlow.accountId(signedInCookie));
        var decided = dispute(check(ANSWERS, request));
        assertThat(decided.path("decision").asString()).isEqualTo("STANDS");
        assertThat(decided.path("decisionReason").isNull()).isTrue();
    }

    private static JsonNode dispute(JsonNode answers) {
        var disputes = answers.path("findings").path(0).path("disputes");
        assertThat(disputes.size()).isOne();
        return disputes.path(0);
    }

    private void chooseNoAi(long account) {
        jdbc.sql("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=:account")
                .param("account", account)
                .update();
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
    void shouldNameTheWorkflowThatAMissingReviewModelStops() {
        data.turnOnAWorkflow(local.workspace().getId());

        var noModel = check(HEALTH, "{}")
                .path("problems")
                .valueStream()
                .filter(problem -> problem.path("code").asString().equals("NO_MODEL"))
                .findFirst()
                .orElseThrow();

        assertThat(noModel.path("evidence").path("workflowKeys").valueStream().map(JsonNode::asString))
                .contains(ReviewIntegrationData.WORKFLOW);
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

        for (String tool : List.of(QUEUE, TIMING, HEALTH, ANSWERS, COMPARISON, FEEDBACK, LIST)) {
            String args = switch (tool) {
                case ANSWERS, COMPARISON -> "{\"reviewId\":\"%s\"}".formatted(UUID.randomUUID());
                case FEEDBACK -> "{\"feedbackId\":\"%s\"}".formatted(UUID.randomUUID());
                case LIST -> "{\"signal\":\"DISPUTED\"}";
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
                                "RUN_STALLED",
                                "QUEUE_STALLED",
                                "REVIEWS_OFF",
                                "AUTOMATIC_REVIEWS_OFF",
                                "NO_MODEL",
                                "UNOFFERED_CAPABILITIES",
                                "UNCAPTURABLE_READS",
                                "COMMENTS_OFF",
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
}
