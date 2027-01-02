package de.tum.cit.aet.hephaestus.evaluation.traces;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.history.FeedbackOfChecks;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardAnswerRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import io.micrometer.core.instrument.MeterRegistry;
import java.lang.reflect.Modifier;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ReviewTraceIntegrationTest extends BaseIntegrationTest {
    private static final Instant AT = Instant.parse("2026-01-01T10:15:30Z");
    private static final String PRIVATE_WORDS = "SENTINEL_PRIVATE_WORDS";

    @Autowired
    private ReviewIntegrationData data;

    @MockitoSpyBean
    private FeedbackOfChecks feedback;

    @Autowired
    private WebTestClient http;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    private Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
    }

    @Test
    void shouldFollowOnePieceOfWorkFromItsEventToTheCommentOnTheWork() {
        var review = data.answered(scenario, AT, ReviewAudience.OPERATIONAL);
        var event = startedByAnEvent(review, "opened");
        var finding = data.commentAt(review, AT);

        var trace = trace(review);

        assertThat(trace.path("contentState").asString()).isEqualTo("SHOWN");
        var content = trace.path("content");
        assertThat(content.path("item").path("id").asString()).isEqualTo(Long.toString(review.getItemId()));
        assertThat(content.path("itemVersion").asString()).isEqualTo(review.getItemVersion());
        assertThat(content.path("origin").asString()).isEqualTo("EVENT");
        assertThat(content.path("startedBy").path("id").asString()).isEqualTo(event.toString());
        assertThat(content.path("startedBy").path("name").asString()).isEqualTo("opened");
        assertQuestion(content, review);
        assertThat(content.path("feedback").path("loaded").asBoolean()).isTrue();
        assertThat(content.path("feedback").path("onWork")).singleElement().satisfies(given -> {
            assertThat(given.path("id").asString()).isEqualTo(finding.toString());
            assertThat(given.path("checkIds").path(0).asString())
                    .isEqualTo(BoardAnswerRows.answerOf(review.getId()).toString());
            assertThat(given.path("state").asString()).isEqualTo("DELIVERED");
            assertThat(given.path("text").isNull()).isTrue();
            assertThat(given.path("textHidden").asBoolean()).isTrue();
            assertThat(given.path("comments")).singleElement().satisfies(comment -> {
                assertThat(comment.path("state").asString()).isEqualTo("UNKNOWN");
                assertThat(comment.path("url").isNull()).isTrue();
            });
        });
        assertThat(content.toString()).doesNotContain("A recorded problem");
    }

    private static void assertQuestion(JsonNode content, Review review) {
        assertThat(content.path("questions")).singleElement().satisfies(question -> {
            assertThat(question.path("reviewId").asString())
                    .isEqualTo(review.getId().toString());
            assertThat(question.path("question").asString()).isEqualTo("Does the board say who does what?");
            assertThat(question.path("answered").asInt()).isOne();
            assertThat(question.path("omissions")).isEmpty();
        });
    }

    @Test
    void shouldSayNothingOfHowAPersonReacted() {
        var review = data.answered(scenario, AT, ReviewAudience.OPERATIONAL);
        var onWork = data.commentAt(review, AT);
        var before = trace(review);

        respond(onWork, review, "NOT_APPLICABLE");

        assertThat(before.path("content").path("feedbackAfterReview"))
                .isEqualTo(json.readTree("{\"work\":\"FEEDBACK\"}"));
        assertThat(before.path("content").path("feedback").path("onWork")).hasSize(1);
        assertThat(trace(review)).isEqualTo(before);
        assertThat(before.toString()).doesNotContain(PRIVATE_WORDS);
    }

    @Test
    void shouldGiveStaffOnlyTheStateAndTheDayOfAPersonalReview() {
        var review = data.answered(scenario, AT, ReviewAudience.PERSONAL);
        data.commentAt(review, AT);

        assertThat(trace(review)).isEqualTo(json.readTree("""
                        {"reviewId": "%s", "audience": "PERSONAL", "status": "COMPLETE", "day": "2026-01-01T00:00:00Z",
                         "contentState": "HIDDEN", "content": null}
                        """.formatted(review.getId())));
    }

    /** Also the reasons that a person's AI choice can cause. The history cannot store a reason that only an answer gives. */
    @Test
    void shouldGiveAnAdminEachStoredReason(@Autowired MonitoredPullRequestData monitored)
            throws IllegalAccessException {
        scenario = monitored.of(scenario);
        assertThat(jdbc.sql("""
                UPDATE github.connected_repository SET visibility_class='WORKSPACE', proof_state='PROVEN',
                    proof_reason='PUBLIC_ON_PROVIDER', repository_visibility_confirmed_at=statement_timestamp(),
                    public_observation_at=statement_timestamp(), %s WHERE workspace_id=:ws
                """.formatted(WITH_CURRENT_ACCESS))
                        .param("ws", scenario.workspace().getId())
                        .update())
                .isOne();
        var review = data.answered(scenario, AT, ReviewAudience.OPERATIONAL);
        var workflowReasons = Stream.concat(
                        Arrays.stream(ReviewStopReason.values()).map(Enum::name), withholdings().stream())
                .collect(Collectors.toSet());
        assertThat(workflowReasons).contains("CONSENT_WITHHELD");
        for (String reason : workflowReasons) {
            jdbc.sql(
                            "UPDATE reviews.review_workflow SET state='WITHHELD',reason=:reason WHERE workspace_id=:ws AND review_id=:review")
                    .param("ws", review.getWorkspaceId())
                    .param("reason", reason)
                    .param("review", review.getId())
                    .update();
            var detail = trace(review);
            assertGives(detail, reason);
            if (reason.equals(ReviewStopReason.LINKED_WORK_NOT_ACCESSIBLE.name()))
                assertThat(detail.toString()).doesNotContain("unreadIssues");
        }
        var event = startedByAnEvent(review, "opened");
        // The history shows SOURCE_UNAVAILABLE from a flag. Only the person who asks reads the others.
        var neverStored = EnumSet.of(
                ReviewRequestReason.SOURCE_UNAVAILABLE,
                ReviewRequestReason.MEMBER_AI_DECLINED,
                ReviewRequestReason.MEMBER_AI_NOT_CHOSEN,
                ReviewRequestReason.REQUESTER_UNLINKED);
        for (var reason : EnumSet.complementOf(neverStored)) {
            OccasionHistory.decide(event, "WITHHELD", reason.name(), null);
            assertGives(trace(review), reason.name());
        }
        for (var reason : neverStored)
            assertThatThrownBy(() -> OccasionHistory.decide(event, "WITHHELD", reason.name(), null))
                    .as(reason.name())
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("ck_review_occasion_reason");
    }

    @Test
    void shouldShowAStateButNoEvidenceWhenTheWorkMayNotBeReadAnyMore() {
        var review = data.answered(scenario, AT, ReviewAudience.OPERATIONAL);
        data.commentAt(review, AT);
        assertThat(jdbc.sql(
                                "UPDATE reviews.review_workflow SET state='WITHHELD',reason='AI_NOT_ALLOWED' WHERE workspace_id=:ws AND review_id=:review")
                        .param("ws", review.getWorkspaceId())
                        .param("review", review.getId())
                        .update())
                .isPositive();

        var trace = trace(review);

        assertThat(trace.toString()).contains("\"NOT_REVIEWED\"").doesNotContain("AI_NOT_ALLOWED");
        assertThat(trace.path("status").asString()).isEqualTo("COMPLETE");
        assertQuestion(trace.path("content"), review);
        assertThat(trace.path("content").path("feedback").path("onWork"))
                .singleElement()
                .satisfies(given -> {
                    assertThat(given.path("text").isNull()).isTrue();
                    assertThat(given.path("textHidden").asBoolean()).isTrue();
                });
        assertThat(trace.toString()).doesNotContain("A recorded problem", "Check this branch");
    }

    @Test
    void shouldShowTheRestWhenTheFeedbackCannotBeLoaded(@Autowired MeterRegistry meters) {
        var review = data.answered(scenario, AT, ReviewAudience.OPERATIONAL);
        var failures = meters.counter("practice.work.lookup.failures", "part", "feedback");
        double before = failures.count();
        doThrow(new IllegalStateException("The feedback cannot be read"))
                .when(feedback)
                .forStaff(anyLong(), any(), any());

        var content = trace(review).path("content");

        assertThat(content.path("feedback").path("loaded").asBoolean()).isFalse();
        assertThat(content.path("feedback").path("onWork")).isEmpty();
        assertQuestion(content, review);
        assertThat(failures.count()).isEqualTo(before + 1);
    }

    @Test
    void shouldNotKnowATrialOfAnotherAdminOrAReviewOfAnotherWorkspace(@Autowired ReviewAdmissionData admissions) {
        var trial = admissions.pending(scenario, AT, null, "trial-version", ReviewOrigin.TRIAL);
        long other =
                Objects.requireNonNull(data.member(scenario.workspace().getId()).getId());
        jdbc.sql("UPDATE review SET requested_by_id=:other WHERE id=:review AND workspace_id=:workspace")
                .param("other", other)
                .param("review", trial.review().getId())
                .param("workspace", scenario.workspace().getId())
                .update();
        var foreign = data.answered(data.inAnotherWorkspace(scenario), AT, ReviewAudience.OPERATIONAL);

        read(trial.review().getId()).expectStatus().isNotFound();
        read(foreign.getId()).expectStatus().isNotFound();
    }

    private static void assertGives(JsonNode trace, String stored) {
        assertThat(trace.path("contentState").asString()).as(stored).isEqualTo("SHOWN");
        assertThat(trace.toString()).as(stored).contains('"' + stored + '"');
    }

    private static Set<String> withholdings() throws IllegalAccessException {
        Set<String> reasons = new HashSet<>();
        for (var field : ReviewWithholdings.class.getFields())
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == String.class)
                reasons.add((String) field.get(null));
        return reasons;
    }

    private WebTestClient.ResponseSpec read(UUID review) {
        return http.get()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/evaluation/traces/reviews/" + review)
                .headers(headers -> headers.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange();
    }

    private JsonNode trace(Review review) {
        return json.readTree(Objects.requireNonNull(read(review.getId())
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody()));
    }

    private UUID startedByAnEvent(Review review, String name) {
        var id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by)
            VALUES(:id,:ws,:item,:name,:version,:at,'WEBHOOK')
            """)
                .param("id", id)
                .param("ws", review.getWorkspaceId())
                .param("item", review.getItemId())
                .param("name", name)
                .param("version", review.getItemVersion())
                .param("at", Timestamp.from(AT))
                .update();
        OccasionHistory.decide(id, "STARTED", null, null);
        jdbc.sql(
                        "UPDATE review SET origin='EVENT',event_id=:event,requested_by_id=NULL WHERE id=:review AND workspace_id=:ws")
                .param("ws", review.getWorkspaceId())
                .param("event", id)
                .param("review", review.getId())
                .update();
        return id;
    }

    private void respond(UUID feedback, Review review, String resolution) {
        jdbc.sql("""
            INSERT INTO feedback_response(id,workspace_id,account_id,finding_version_id,resolution,comment,created_at)
            VALUES(:id,:ws,:account,:feedback,:resolution,:words,:at)
            """)
                .param("id", UUID.randomUUID())
                .param("ws", review.getWorkspaceId())
                .param("account", review.getRequestedById())
                .param("feedback", feedback)
                .param("resolution", resolution)
                .param("words", PRIVATE_WORDS)
                .param("at", Timestamp.from(AT))
                .update();
    }
}
