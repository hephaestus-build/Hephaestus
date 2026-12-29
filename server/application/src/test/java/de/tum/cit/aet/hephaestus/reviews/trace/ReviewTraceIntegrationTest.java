package de.tum.cit.aet.hephaestus.reviews.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackOfResults;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewDetailQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.ReviewResultQueryService;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidenceQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepFixtures;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepQuery;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.lang.reflect.Modifier;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ReviewTraceIntegrationTest extends BaseIntegrationTest {
    private static final Instant AT = Instant.parse("2026-01-01T10:15:30Z");
    private static final String URL = "https://github.com/example/repository/pull/1#comment-1";
    private static final String PRIVATE_WORDS = "SENTINEL_PRIVATE_WORDS";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private WebTestClient http;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private PlatformTransactionManager transactions;

    @MockitoBean
    private EvidenceAuthorization evidenceAuthorization;

    private Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
    }

    @Test
    void shouldFollowOnePieceOfWorkFromItsEventToThePublishedComment() {
        var result = data.operationalResult(scenario, ResultOutcome.NOT_MET, AT);
        permit(result);
        var event = startedByAnEvent(result, "scm.pull_request.opened");
        var feedback = feedback(result, "ON_WORK", "Say why the change is needed.");
        comment(feedback);

        var trace = trace(result);

        assertThat(trace.path("contentState").asString()).isEqualTo("SHOWN");
        var content = trace.path("content");
        assertThat(content.path("item").path("id").asString()).isEqualTo(Long.toString(result.getItemId()));
        assertThat(content.path("itemVersion").asString()).isEqualTo(result.getItemVersion());
        assertThat(content.path("origin").asString()).isEqualTo("EVENT");
        assertThat(content.path("startedBy").path("id").asString()).isEqualTo(event.toString());
        assertThat(content.path("startedBy").path("name").asString()).isEqualTo("scm.pull_request.opened");
        assertThat(content.path("practices")).singleElement().satisfies(practice -> {
            assertThat(practice.path("practiceSlug").asString())
                    .isEqualTo(scenario.practice().getSlug());
            assertThat(practice.path("status").asString()).isEqualTo("DONE");
        });
        assertThat(content.path("results").path("total").asInt()).isEqualTo(1);
        assertThat(content.path("results").path("shown")).singleElement().satisfies(shown -> {
            assertThat(shown.path("id").asString()).isEqualTo(result.getId().toString());
            assertThat(shown.path("subject").path("person").path("accountId").asString())
                    .isEqualTo(
                            Objects.requireNonNull(scenario.account().getId()).toString());
            assertThat(shown.path("practiceSlug").asString())
                    .isEqualTo(scenario.practice().getSlug());
            assertThat(shown.path("outcome").asString()).isEqualTo("NOT_MET");
            assertThat(shown.path("summary").asString()).isEqualTo("Recorded result");
            assertThat(shown.path("evidenceHidden").asBoolean()).isFalse();
            // The result and its problem cite one place.
            assertThat(shown.path("places")).singleElement().satisfies(place -> {
                assertThat(place.path("path").asString()).isEqualTo("src/Main.java");
                assertThat(place.path("startLine").asInt()).isEqualTo(1);
            });
        });
        assertThat(content.path("feedback").path("loaded").asBoolean()).isTrue();
        assertThat(content.path("feedback").path("onWork")).singleElement().satisfies(given -> {
            assertThat(given.path("id").asString()).isEqualTo(feedback.toString());
            assertThat(given.path("resultIds").path(0).asString())
                    .isEqualTo(result.getId().toString());
            assertThat(given.path("text").asString()).isEqualTo("Say why the change is needed.");
            assertThat(given.path("comments")).singleElement().satisfies(comment -> {
                assertThat(comment.path("state").asString()).isEqualTo("POSTED");
                assertThat(comment.path("url").asString()).isEqualTo(URL);
            });
        });
        // The words of the work stay with the detail of a result.
        assertThat(content.toString()).doesNotContain("changed();");
    }

    @Test
    void shouldSayNothingOfHowAPersonReacted() {
        var result = data.operationalResult(scenario, ResultOutcome.NOT_MET, AT);
        permit(result);
        var onWork = feedback(result, "ON_WORK", "Words on the work");
        comment(onWork);
        var onPage = feedback(result, "PRACTICE_PAGE", PRIVATE_WORDS);
        var before = trace(result);

        respond(onWork, result, "DISAGREE");
        respond(onPage, result, "DISAGREE");
        noteKeptBackAfterAReaction(onWork);

        assertThat(before.path("content").path("feedbackAfterReview"))
                .isEqualTo(json.readTree("{\"work\":\"FEEDBACK\"}"));
        assertThat(before.path("content").path("feedback").path("onPracticePage"))
                .singleElement()
                .satisfies(page -> assertThat(page.propertyNames()).containsExactlyInAnyOrder("id", "resultIds"));
        assertThat(before.toString()).doesNotContain(PRIVATE_WORDS);
        assertThat(trace(result)).isEqualTo(before);
    }

    @Test
    void shouldGiveStaffOnlyTheStateAndTheDayOfAPersonalReview() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, AT);
        permit(result);
        comment(feedback(result, "ON_WORK", PRIVATE_WORDS));

        assertThat(trace(result)).isEqualTo(json.readTree("""
                        {"reviewId": "%s", "audience": "PERSONAL", "status": "COMPLETE", "day": "2026-01-01T00:00:00Z",
                         "contentState": "HIDDEN", "content": null}
                        """.formatted(result.getReviewId())));
    }

    /** BOARD_REVIEWS_OFF is a rule of the workspace. It names no person and no member's choice. */
    @Test
    void shouldGiveNoReasonThatNamesWhatAPersonChoseAboutAi() throws IllegalAccessException {
        var result = data.operationalResult(scenario, ResultOutcome.NOT_MET, AT);
        permit(result);
        var practiceReasons = Stream.concat(
                        Arrays.stream(ReviewStopReason.values()).map(Enum::name), withholdings().stream())
                .collect(Collectors.toSet());
        assertThat(practiceReasons).contains("CONSENT_WITHHELD");
        for (String reason : practiceReasons) {
            jdbc.sql("UPDATE review_practice SET status='WITHHELD',reason=:reason WHERE review_id=:review")
                    .param("reason", reason)
                    .param("review", result.getReviewId())
                    .update();
            var detail = trace(result);
            assertNamesNoChoice(detail, reason);
            if (reason.equals(ReviewStopReason.LINKED_WORK_NOT_ACCESSIBLE.name()))
                assertThat(detail.toString()).doesNotContain("unreadIssues", "NOT_OPENED", "NO_ACCESS");
        }
        var event = startedByAnEvent(result, "scm.pull_request.opened");
        for (var reason : ReviewRequestReason.values()) {
            if (reason == ReviewRequestReason.SOURCE_UNAVAILABLE) continue;
            OccasionHistory.decide(event, "WITHHELD", reason.name(), null);
            assertNamesNoChoice(trace(result), reason.name());
        }
        // The history shows this reason from a flag. A rollback could not restore a row that stores it.
        assertThatThrownBy(() ->
                        OccasionHistory.decide(event, "WITHHELD", ReviewRequestReason.SOURCE_UNAVAILABLE.name(), null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_review_occasion_reason");
    }

    @Test
    void shouldShowAStateButNoEvidenceWhenTheWorkMayNotBeReadAnyMore() {
        var result = data.operationalResult(scenario, ResultOutcome.NOT_MET, AT);
        feedback(result, "ON_WORK", "Words about the work");

        var trace = trace(result);

        assertThat(trace.path("status").asString()).isEqualTo("COMPLETE");
        assertThat(trace.path("content").path("results").path("shown"))
                .singleElement()
                .satisfies(shown -> {
                    assertThat(shown.path("evidenceHidden").asBoolean()).isTrue();
                    assertThat(shown.path("subject").isNull()).isTrue();
                    assertThat(shown.path("outcome").asString()).isEqualTo("NOT_MET");
                    assertThat(shown.path("summary").isNull()).isTrue();
                    assertThat(shown.path("problems")).isEmpty();
                    assertThat(shown.path("places")).isEmpty();
                });
        assertThat(trace.path("content").path("feedback").path("onWork"))
                .singleElement()
                .satisfies(given -> {
                    assertThat(given.path("text").isNull()).isTrue();
                    assertThat(given.path("textHidden").asBoolean()).isTrue();
                });
        assertThat(trace.toString())
                .doesNotContain("Recorded result", "A recorded problem", "src/Main.java", "Words about the work");
    }

    @Test
    void shouldLinkOnlyToARetainedCallInTheSameReviewAndCopy() {
        var result = data.resultWithoutPerson(scenario, ResultOutcome.MET, AT);
        var other = data.resultWithoutPerson(scenario, ResultOutcome.MET, AT.plusSeconds(1));
        permit(result, other);
        var ws = result.getWorkspaceId();
        var call = ReviewStepFixtures.store(ws, data.job(result), "read", ReviewStepView.State.SUCCEEDED, "{}");
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update("""
                UPDATE result r SET evidence_copy_id=s.evidence_copy_id,
                    evidence=jsonb_set(r.evidence,'{citations,0,call}',to_jsonb(s.id))
                FROM review_step s WHERE r.workspace_id=? AND r.id IN (?,?) AND s.workspace_id=r.workspace_id AND s.id=?
                """, ws, result.getId(), other.getId(), call);
        String place = "/content/results/shown/0/places/0";
        var initial = trace(result);
        assertThat(initial.at("/content/results/shown/0/subject/person").isNull())
                .isTrue();
        assertThat(initial.at(place).path("callId").asString()).isEqualTo(call.toString());

        var unrelated = trace(other).at(place);
        assertThat(unrelated.path("path").asString()).isEqualTo("src/Main.java");
        assertThat(unrelated.path("callId").isNull()).isTrue();

        owner.update(
                "UPDATE review_step SET evidence_copy_id=gen_random_uuid() WHERE workspace_id=? AND id=?", ws, call);
        assertThat(trace(result).at(place).path("callId").isNull()).isTrue();

        owner.update("""
                UPDATE review_step s SET evidence_copy_id=r.evidence_copy_id,content=NULL
                FROM result r WHERE r.workspace_id=? AND r.id=? AND s.workspace_id=r.workspace_id AND s.id=?
                """, ws, result.getId(), call);
        assertThat(trace(result).at(place).path("callId").isNull()).isTrue();
    }

    @Test
    void shouldShowNoPlaceOfAMigratedResultWithACitationThatNamesNoSource() {
        var result = data.operationalResult(scenario, ResultOutcome.NOT_MET, AT);
        permit(result);
        // Only a migration writes such a row, and the guard for new results refuses it.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.sql("SET LOCAL session_replication_role=replica").update();
            jdbc.sql("""
                UPDATE result SET evidence_version=0,
                    evidence=jsonb_set(evidence,'{citations}',evidence->'citations' || '[{}]'::jsonb)
                WHERE workspace_id=:ws AND id=:id
                """)
                    .param("ws", result.getWorkspaceId())
                    .param("id", result.getId())
                    .update();
        });

        var trace = trace(result);

        assertThat(trace.path("content").path("results").path("shown"))
                .singleElement()
                .satisfies(shown -> {
                    assertThat(shown.path("evidenceHidden").asBoolean()).isFalse();
                    assertThat(shown.path("summary").asString()).isEqualTo("Recorded result");
                    assertThat(shown.path("places")).isEmpty();
                });
    }

    @Test
    void shouldShowTheRestWhenTheFeedbackCannotBeLoaded(
            @Autowired ReviewSummaryQueryService reviews,
            @Autowired ReviewDetailQueryService details,
            @Autowired ReviewResultQueryService results,
            @Autowired ResultRepository resultRows,
            @Autowired ReviewStepQuery steps,
            @Autowired ProductReferenceQuery references,
            @Autowired ResultEvidenceQuery evidence) {
        var result = data.operationalResult(scenario, ResultOutcome.NOT_MET, AT);
        permit(result);
        feedback(result, "ON_WORK", "Words");
        var meters = new SimpleMeterRegistry();
        var unavailable = mock(FeedbackOfResults.class);
        when(unavailable.forStaff(anyLong(), anyCollection()))
                .thenThrow(new IllegalStateException("The feedback cannot be read"));
        var service = new ReviewTraceService(
                reviews, details, results, resultRows, steps, references, evidence, unavailable, json, meters);

        var content = Objects.requireNonNull(service.forStaff(
                        result.getWorkspaceId(),
                        result.getReviewId(),
                        Objects.requireNonNull(scenario.account().getId()))
                .content());

        assertThat(content.feedback().loaded()).isFalse();
        assertThat(content.feedback().onWork()).isEmpty();
        assertThat(content.practices()).hasSize(1);
        assertThat(content.results().shown())
                .singleElement()
                .satisfies(shown -> assertThat(shown.id()).isEqualTo(result.getId()));
        assertThat(meters.counter("practice.work.lookup.failures", "part", "feedback")
                        .count())
                .isEqualTo(1);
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
        var foreign = data.operationalResult(data.scenario(), ResultOutcome.MET, AT);

        read(trial.review().getId()).expectStatus().isNotFound();
        read(foreign.getReviewId()).expectStatus().isNotFound();
    }

    private static void assertNamesNoChoice(JsonNode trace, String stored) {
        assertThat(trace.path("contentState").asString()).as(stored).isEqualTo("SHOWN");
        assertThat(trace.toString()).as(stored).doesNotContain("CONSENT", "MEMBER_AI", "AI_DECLINED");
    }

    private static Set<String> withholdings() throws IllegalAccessException {
        Set<String> reasons = new HashSet<>();
        for (var field : ReviewWithholdings.class.getFields())
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == String.class)
                reasons.add((String) field.get(null));
        return reasons;
    }

    private void permit(Result... results) {
        var permitted = Arrays.stream(results).map(Result::getId).collect(Collectors.toSet());
        when(evidenceAuthorization.permitsAll(anyLong(), anyCollection(), any()))
                .thenAnswer(call -> {
                    Collection<?> asked = call.getArgument(1);
                    return asked.isEmpty() ? Set.of() : permitted;
                });
    }

    private WebTestClient.ResponseSpec read(UUID review) {
        return http.get()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews/" + review
                        + "/trace")
                .headers(headers -> headers.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange();
    }

    private JsonNode trace(Result result) {
        return json.readTree(Objects.requireNonNull(read(result.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody()));
    }

    private UUID startedByAnEvent(Result result, String name) {
        var id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by)
            VALUES(:id,:ws,:item,:name,:version,:at,'WEBHOOK')
            """)
                .param("id", id)
                .param("ws", result.getWorkspaceId())
                .param("item", result.getItemId())
                .param("name", name)
                .param("version", result.getItemVersion())
                .param("at", Timestamp.from(AT))
                .update();
        OccasionHistory.decide(id, "STARTED", null, null);
        jdbc.sql("UPDATE review SET origin='EVENT',event_id=:event,requested_by_id=NULL WHERE id=:review")
                .param("event", id)
                .param("review", result.getReviewId())
                .update();
        return id;
    }

    private UUID feedback(Result result, String destination, String body) {
        var id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,delivered_at)
            VALUES(:id,:ws,:review,:item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),:developer,:destination,'DELIVERED',:body,:at,:at)
            """)
                .param("id", id)
                .param("ws", result.getWorkspaceId())
                .param("review", result.getReviewId())
                .param("item", result.getItemId())
                .param("developer", result.getDeveloperId())
                .param("destination", destination)
                .param("body", body)
                .param("at", Timestamp.from(AT))
                .update();
        jdbc.sql("""
            INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)
            VALUES(:id,:ws,:feedback,:result,:developer,0)
            """)
                .param("id", UUID.randomUUID())
                .param("ws", result.getWorkspaceId())
                .param("feedback", id)
                .param("result", result.getId())
                .param("developer", result.getDeveloperId())
                .update();
        return id;
    }

    private void comment(UUID feedback) {
        JdbcClient.create(PostgreSQLTestContainer.ownerJdbc())
                .sql("""
                WITH sample (id,workspace_id,feedback_id,kind,position,path,body,state,external_ref,external_url,created_at,write_started_at,posted_at) AS (
                 VALUES (CAST(:id AS uuid),:ws,CAST(:feedback AS uuid),'FILE_NOTE',0,'src/Main.java','Copy text','POSTED','comment-1',:url,CAST(:at AS timestamptz),CAST(:at AS timestamptz),CAST(:at AS timestamptz))
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position,path,body,created_at)
                 SELECT id,workspace_id,feedback_id,kind,position,path,body,created_at FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,external_ref,external_url,write_started_at,posted_at)
                SELECT id,workspace_id,feedback_id,'PRESENT','PRESENT',
                       state,external_ref,external_url,write_started_at,posted_at FROM sample JOIN stored USING(id)
                """)
                .param("id", UUID.randomUUID())
                .param("ws", scenario.workspace().getId())
                .param("feedback", feedback)
                .param("url", URL)
                .param("at", Timestamp.from(AT))
                .update();
    }

    private void noteKeptBackAfterAReaction(UUID feedback) {
        JdbcClient.create(PostgreSQLTestContainer.ownerJdbc())
                .sql("""
                WITH sample (id,workspace_id,feedback_id,kind,position,path,body,state,stop_reason,created_at) AS (
                 VALUES (CAST(:id AS uuid),:ws,CAST(:feedback AS uuid),'FILE_NOTE',1,'src/Main.java','Not sent again','WITHHELD','REACTED_DISAGREE',CAST(:at AS timestamptz))
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position,path,body,created_at,stop_reason)
                 SELECT id,workspace_id,feedback_id,kind,position,path,body,created_at,CASE WHEN state='WITHHELD' OR stop_reason NOT IN ('DELIVERY_UNCONFIRMED','WRITTEN_BY_ANOTHER_ACCOUNT') THEN stop_reason END FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,stop_reason)
                SELECT id,workspace_id,feedback_id,'PRESENT','NOTHING',
                       state,CASE WHEN state<>'WITHHELD' AND stop_reason IN ('DELIVERY_UNCONFIRMED','WRITTEN_BY_ANOTHER_ACCOUNT') THEN stop_reason END FROM sample JOIN stored USING(id)
                """)
                .param("id", UUID.randomUUID())
                .param("ws", scenario.workspace().getId())
                .param("feedback", feedback)
                .param("at", Timestamp.from(AT))
                .update();
    }

    private void respond(UUID feedback, Result result, String resolution) {
        jdbc.sql("""
            INSERT INTO feedback_response(id,workspace_id,feedback_id,resolution,comment,created_at)
            VALUES(:id,:ws,:feedback,:resolution,'Private answer',:at)
            """)
                .param("id", UUID.randomUUID())
                .param("ws", result.getWorkspaceId())
                .param("feedback", feedback)
                .param("resolution", resolution)
                .param("at", Timestamp.from(AT))
                .update();
    }
}
