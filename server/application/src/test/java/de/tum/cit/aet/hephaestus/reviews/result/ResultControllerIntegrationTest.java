package de.tum.cit.aet.hephaestus.reviews.result;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ResultMarkDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultStore;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;

class ResultControllerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    RepositoryReadAccess access;

    @Autowired
    ResultPresentation presentation;

    @Autowired
    ResultCommunicationRepository communication;

    @Autowired
    ResultFeedback resultFeedback;

    @Autowired
    ResultRepository results;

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
    void shouldReturnNoDetailsWhenTheResultOrCitationIsUnavailable() {
        var result = data.result(scenario, ResultOutcome.MET, Instant.now());
        for (String path : List.of(
                UUID.randomUUID() + "/evidence/HEADER",
                result.getId() + "/evidence/CITATION?index=2147483647",
                result.getId() + "/evidence/PROBLEM?problemId=" + UUID.randomUUID(),
                result.getId() + "/evidence/QUESTION?index=-1")) {
            get("/practices/results/" + path)
                    .expectStatus()
                    .isOk()
                    .expectHeader()
                    .valueEquals("Cache-Control", "no-store")
                    .expectBody(String.class)
                    .isEqualTo("{\"kind\":\"UNAVAILABLE\"}");
        }
        get("/practices/results/" + result.getId() + "/evidence/CITATION?index=oops")
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    @Test
    void detailUsesDecimalItemAndVersionIds() {
        var r = data.result(scenario, ResultOutcome.MET, Instant.now());
        get("/practices/results/" + r.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.id")
                .isEqualTo(r.getId().toString())
                .jsonPath("$.reviewId")
                .isEqualTo(r.getReviewId().toString())
                .jsonPath("$.item.id")
                .isEqualTo(Long.toString(r.getItemId()))
                .jsonPath("$.practiceVersionId")
                .isEqualTo(Long.toString(Objects.requireNonNull(r.getPracticeVersionId())))
                .jsonPath("$.outcome")
                .isEqualTo("MET");
    }

    private Result capturedResult(ResultOutcome outcome, Instant at) {
        return data.resultWithCustody(
                scenario,
                outcome,
                at,
                at,
                "version-" + UUID.randomUUID(),
                new HistoryCustody(true, false, List.of(), List.of(), List.of()));
    }

    private void reviewedPullRequest(MonitoredPullRequestData monitored) {
        scenario = monitored.of(scenario);
        long workspaceId = scenario.workspace().getId();
        long connectionId = Objects.requireNonNull(scenario.item().getConnectionId());
        int updated = jdbc.sql("""
                UPDATE repository_to_monitor SET visibility_class = 'WORKSPACE', proof_state = 'PROVEN',
                    proof_reason = 'PUBLIC_ON_PROVIDER', repository_visibility_confirmed_at = statement_timestamp(),
                    public_observation_at = statement_timestamp(), %s
                WHERE workspace_id = :ws AND connection_id = :connection
                """.formatted(WITH_CURRENT_ACCESS))
                .param("ws", workspaceId)
                .param("connection", connectionId)
                .update();
        assertThat(updated).isOne();
        assertThat(access.features(workspaceId, scenarioAccountId).keySet())
                .extracting(RepositoryReadAccess.Source::connectionId)
                .containsOnly(connectionId);
    }

    @Test
    void shouldShowOnlyTheRecordedComparisonWhileBothResultsAreUnmarked(
            @Autowired MonitoredPullRequestData monitored, @Autowired ResultStore store) {
        reviewedPullRequest(monitored);
        long ws = scenario.workspace().getId();
        var now = Instant.now();
        var prior = capturedResult(ResultOutcome.NOT_MET, now.minusSeconds(30));
        data.end(prior, now.minusSeconds(25));
        var next = capturedResult(ResultOutcome.MET, now.minusSeconds(20));
        var items = List.of(prior.getItemId());
        assertThat(results.latestOwnActivityResults(ws, scenarioAccountId, items))
                .containsExactly(next.getId());
        var other = data.scenario();
        assertThat(results.latestOwnActivityResults(other.workspace().getId(), scenarioAccountId, items))
                .isEmpty();
        assertThat(results.latestOwnActivityResults(
                        ws, Objects.requireNonNull(other.account().getId()), items))
                .isEmpty();
        var path = "/practices/results/" + prior.getId();
        get(path).expectStatus().isOk().expectBody().jsonPath("$.followUps").isEmpty();
        var problem = jdbc.sql("""
            INSERT INTO problem_lineage(id, workspace_id, result_id, prior_result_id, prior_problem_id, comparison, recorded_at)
            SELECT gen_random_uuid(), workspace_id, :next, result_id, id, 'ABSENT', now()
            FROM problem WHERE workspace_id=:ws AND result_id=:prior RETURNING prior_problem_id
            """)
                .param("ws", ws)
                .param("prior", prior.getId())
                .param("next", next.getId())
                .query(UUID.class)
                .single();
        get(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.followUps[0].priorProblemId")
                .isEqualTo(problem.toString())
                .jsonPath("$.followUps[0].resultId")
                .isEqualTo(next.getId().toString())
                .jsonPath("$.followUps[0].comparison")
                .isEqualTo("ABSENT")
                .jsonPath("$.followUps[0].itemVersion")
                .isEqualTo(Objects.requireNonNull(next.getItemVersion()))
                .jsonPath("$.followUps[0].problemId")
                .doesNotExist()
                .jsonPath("$.followUps[0].reviewedHead")
                .doesNotExist();
        store.mark(ws, next.getId(), ResultMarkKind.INCORRECT, scenarioAccountId, "Wrong comparison.");
        get(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.followUps")
                .isEmpty()
                .jsonPath("$.summary")
                .isEqualTo(Objects.requireNonNull(prior.getSummary()));
    }

    @Test
    void shouldReadLatestFeedbackFactsAndKeepThemScopedToTheResultOwner(@Autowired MonitoredPullRequestData monitored) {
        reviewedPullRequest(monitored);
        var at = Instant.now().minusSeconds(30).truncatedTo(ChronoUnit.MICROS);
        var result = capturedResult(ResultOutcome.NOT_MET, at);
        var feedback = UUID.randomUUID();
        var copy = FeedbackIds.copy(feedback, FeedbackCopyKind.SUMMARY, 0);
        long ws = scenario.workspace().getId();
        var url = "https://github.com/example/project/pull/1#issuecomment-1";
        jdbc.sql(
                        "INSERT INTO"
                                + " feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,delivered_at)"
                                + " VALUES(:id,:ws,:review,:item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),:developer,'ON_WORK','DELIVERED','Review this change.',:at,:at)")
                .param("id", feedback)
                .param("ws", ws)
                .param("review", result.getReviewId())
                .param("item", result.getItemId())
                .param("developer", scenarioAccountId)
                .param("at", Timestamp.from(at))
                .update();
        jdbc.sql("INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)"
                        + " VALUES(:id,:ws,:feedback,:result,:developer,0)")
                .param("id", UUID.randomUUID())
                .param("ws", ws)
                .param("feedback", feedback)
                .param("result", result.getId())
                .param("developer", scenarioAccountId)
                .update();
        JdbcClient.create(PostgreSQLTestContainer.ownerJdbc())
                .sql("""
                WITH sample (id,workspace_id,feedback_id,kind,position,state,write_key,write_marker,write_started_at,external_ref,external_url,posted_at,created_at) AS (
                 VALUES (CAST(:id AS uuid),:ws,CAST(:feedback AS uuid),'SUMMARY',0,'POSTED',:key,:marker,CAST(:at AS timestamptz),'copy-1',:url,CAST(:at AS timestamptz),CAST(:at AS timestamptz))
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position,created_at)
                 SELECT id,workspace_id,feedback_id,kind,position,created_at FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,write_key,write_marker,write_started_at,external_ref,external_url,posted_at)
                SELECT id,workspace_id,feedback_id,'PRESENT','PRESENT',
                       state,write_key,write_marker,write_started_at,external_ref,external_url,posted_at FROM sample JOIN stored USING(id)
                """)
                .param("id", copy)
                .param("ws", ws)
                .param("feedback", feedback)
                .param("key", copy.toString())
                .param("marker", FeedbackTestMarkers.copyMarker(copy))
                .param("at", Timestamp.from(at))
                .param("url", url)
                .update();
        jdbc.sql("INSERT INTO feedback_response(id,workspace_id,feedback_id,resolution,usefulness,comment,created_at)"
                        + " VALUES(:id,:ws,:feedback,'DISAGREE','HELPFUL','This is already covered.',:at)")
                .param("id", UUID.randomUUID())
                .param("ws", ws)
                .param("feedback", feedback)
                .param("at", Timestamp.from(at))
                .update();
        get("/practices/results/" + result.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.feedback[0].id")
                .isEqualTo(feedback.toString())
                .jsonPath("$.feedback[0].response.resolution")
                .isEqualTo("DISAGREE")
                .jsonPath("$.feedback[0].response.usefulness")
                .isEqualTo("HELPFUL")
                .jsonPath("$.feedback[0].copies[0].kind")
                .isEqualTo("SUMMARY")
                .jsonPath("$.feedback[0].copies[0].kindLabel.code")
                .isEqualTo("feedback.copy-kind.summary")
                .jsonPath("$.feedback[0].copies[0].kindLabel.text")
                .isEqualTo("Summary")
                .jsonPath("$.feedback[0].copies[0].externalUrl")
                .isEqualTo(url);
        String opened = "/practices/results/" + result.getId() + "/evidence/";
        get(opened + "HEADER")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.kind")
                .isEqualTo("HEADER")
                .jsonPath("$.source.title")
                .isEqualTo("Standing work")
                .jsonPath("$.version")
                .isEqualTo("a".repeat(40));
        get(opened + "COMMENT")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.kind")
                .isEqualTo("COMMENT")
                .jsonPath("$.text")
                .isEqualTo("Review this change.")
                .jsonPath("$.sentAt")
                .exists();
        jdbc.sql("INSERT INTO feedback_decision(id,workspace_id,feedback_id,action,actor_account_id,note,decided_at)"
                        + " VALUES(:id,:ws,:feedback,'WITHDRAW',:actor,'Withdraw this note.',:at)")
                .param("id", UUID.randomUUID())
                .param("ws", ws)
                .param("feedback", feedback)
                .param("actor", scenarioAccountId)
                .param("at", Timestamp.from(at))
                .update();
        assertThat(presentation.boundFeedback(result)).singleElement().satisfies(row -> {
            assertThat(row.id()).isEqualTo(feedback);
            assertThat(row.withdrawn()).isTrue();
            assertThat(row.deliveredAt()).isEqualTo(at);
        });
        get(opened + "COMMENT")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.kind")
                .isEqualTo("UNAVAILABLE");
        // The developer's own result leaves a withdrawn piece out; the admin's bound read above keeps it.
        get("/practices/results/" + result.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.feedback.length()")
                .isEqualTo(0);
        var other = data.scenario();
        var foreign = data.result(other, ResultOutcome.MET, Instant.now());
        get("/practices/results/" + foreign.getId() + "/evidence/HEADER")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.kind")
                .isEqualTo("UNAVAILABLE");
        assertThat(communication.boundFeedback(other.workspace().getId(), result.getId()))
                .isEmpty();
        assertThat(resultFeedback.own(ws, Objects.requireNonNull(other.account().getId()), List.of(result.getId())))
                .isEmpty();
        jdbc.sql("INSERT INTO feedback_decision(id,workspace_id,feedback_id,action,actor_account_id,note,decided_at)"
                        + " VALUES(:id,:ws,:feedback,'RESTORE',:actor,'Restore this note.',:at)")
                .param("id", UUID.randomUUID())
                .param("ws", ws)
                .param("feedback", feedback)
                .param("actor", scenarioAccountId)
                .param("at", Timestamp.from(at.plusSeconds(2)))
                .update();
        jdbc.sql("INSERT INTO feedback_response(id,workspace_id,feedback_id,resolution,created_at)"
                        + " VALUES(:id,:ws,:feedback,'ADDRESSED',:at)")
                .param("id", UUID.randomUUID())
                .param("ws", ws)
                .param("feedback", feedback)
                .param("at", Timestamp.from(at.plusSeconds(1)))
                .update();
        get("/practices/results/" + result.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.feedback[0].response.resolution")
                .isEqualTo("ADDRESSED")
                .jsonPath("$.feedback[0].response.comment")
                .doesNotExist();
    }

    @Test
    void foreignWorkspaceResultIsNotVisible() {
        var other = data.scenario();
        var r = data.result(other, ResultOutcome.MET, Instant.now());
        get("/practices/results/" + r.getId()).expectStatus().isNotFound().expectBody(Void.class);
    }

    @Test
    void anotherDevelopersResultIsNotVisible() {
        var r = data.result(scenario, ResultOutcome.MET, Instant.now());
        var other = data.member(scenario.workspace().getId());
        http.get()
                .uri(root() + "/practices/results/" + r.getId())
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + other.getId()))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldListOnlyTheCallersOwnResultsWhenAnotherMemberAsksForTheSameWork() {
        var own = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        var other = data.member(scenario.workspace().getId());
        String byItem = root() + "/practices/results?itemId=" + own.getItemId();

        get("/practices/results?itemId=" + own.getItemId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[*].id")
                .value(ids -> assertThat(ids.toString()).contains(own.getId().toString()));
        http.get()
                .uri(byItem)
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + other.getId()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[*].id")
                .value(ids ->
                        assertThat(ids.toString()).doesNotContain(own.getId().toString()));
    }

    @Test
    void shouldLabelEachListedResultByItsOutcomeCurrentnessAndOrigin() {
        var own = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        get("/practices/results?itemId=" + own.getItemId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].outcomeLabel.code")
                .isEqualTo("practice.outcome.not-met")
                .jsonPath("$.content[0].outcomeLabel.text")
                .isEqualTo("Not met")
                .jsonPath("$.content[0].currentnessLabel.code")
                .value(code -> assertThat(code.toString()).startsWith("practice.currentness."))
                .jsonPath("$.content[0].originLabel.code")
                .value(code -> assertThat(code.toString()).startsWith("review.origin."));
    }

    @Test
    void currentAndEndedResultsRemainInHistory() {
        var old = data.result(scenario, ResultOutcome.MET, Instant.now().minusSeconds(60));
        data.end(old, Instant.now().minusSeconds(30));
        data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        get("/practices/results")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(2);
    }

    @Test
    void shouldShowOnlyTheOwnerTheReasonWhileTheIncorrectMarkIsActive() {
        var result = data.operationalResult(scenario, ResultOutcome.NOT_MET, Instant.now());
        var reason = "The change already has a regression test.";
        var detailPath = "/practices/results/" + result.getId();
        var marksPath = root() + "/practices/reviews/results/" + result.getId() + "/marks";
        var created = http.post()
                .uri(marksPath)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .bodyValue(Map.of("kind", "INCORRECT", "reason", reason))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(ResultMarkDTO.class)
                .returnResult()
                .getResponseBody();
        var mark = Objects.requireNonNull(created);

        var other = data.member(scenario.workspace().getId());
        http.get()
                .uri(root() + detailPath)
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + other.getId()))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        get(detailPath)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.outcome")
                .isEqualTo("NOT_MET")
                .jsonPath("$.markedIncorrectAt")
                .isNotEmpty()
                .jsonPath("$.markedIncorrectReason")
                .isEqualTo(reason);

        http.method(HttpMethod.DELETE)
                .uri(marksPath + "/" + mark.id())
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .bodyValue(Map.of("reason", "The mark was applied to the wrong observation."))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        get(detailPath)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.markedIncorrectAt")
                .value(value -> assertThat(value).isNull())
                .jsonPath("$.markedIncorrectReason")
                .value(value -> assertThat(value).isNull());
    }

    @Test
    void unauthenticatedRequestIsRejected() {
        http.get()
                .uri(root() + "/practices/results")
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }
}
