package de.tum.cit.aet.hephaestus.reviews.check;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.ai.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.review.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.CheckMarkDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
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

class CheckControllerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    @Autowired
    @FixtureSql.Rows
    JdbcClient jdbc;

    @Autowired
    RepositoryReadAccess access;

    @Autowired
    CheckPresentation presentation;

    @Autowired
    CheckCommunicationRepository communication;

    @Autowired
    CheckFeedback checkFeedback;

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
        var check = data.check(scenario, CheckOutcome.MET, Instant.now());
        for (String path : List.of(
                UUID.randomUUID() + "/evidence/HEADER",
                check.getId() + "/evidence/CITATION?index=2147483647",
                check.getId() + "/evidence/PROBLEM?problemId=" + UUID.randomUUID(),
                check.getId() + "/evidence/QUESTION?index=-1")) {
            get("/practices/checks/" + path)
                    .expectStatus()
                    .isOk()
                    .expectHeader()
                    .valueEquals("Cache-Control", "no-store")
                    .expectBody(String.class)
                    .isEqualTo("{\"kind\":\"UNAVAILABLE\"}");
        }
        get("/practices/checks/" + check.getId() + "/evidence/CITATION?index=oops")
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    @Test
    void detailUsesDecimalItemAndVersionIds() {
        var r = data.check(scenario, CheckOutcome.MET, Instant.now());
        get("/practices/checks/" + r.getId())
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

    private ReviewCheck capturedCheck(CheckOutcome outcome, Instant at) {
        return data.checkWithCustody(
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
        long connectionId = Objects.requireNonNull(scenario.item().getActingConnectionId());
        int updated = jdbc.sql("""
                UPDATE github.connected_repository SET visibility_class = 'WORKSPACE', proof_state = 'PROVEN',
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
    void shouldShowWhatTheNextResultRecordedOfAProblemWhileItIsUnmarked(
            @Autowired MonitoredPullRequestData monitored, @Autowired CheckMarkService marks) {
        reviewedPullRequest(monitored);
        long ws = scenario.workspace().getId();
        var now = Instant.now();
        var prior = capturedCheck(CheckOutcome.NOT_MET, now.minusSeconds(30));
        var next = capturedCheck(CheckOutcome.MET, now.minusSeconds(20));
        var path = "/practices/checks/" + prior.getId();
        get(path).expectStatus().isOk().expectBody().jsonPath("$.followUps").isEmpty();
        var problem = jdbc.sql("""
            INSERT INTO problem_absence(workspace_id, check_id, problem_id)
            SELECT workspace_id, :next, problem_id
            FROM finding WHERE workspace_id=:ws AND check_id=:prior RETURNING problem_id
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
                .jsonPath("$.followUps[0].checkId")
                .isEqualTo(next.getId().toString())
                .jsonPath("$.followUps[0].comparison")
                .isEqualTo("ABSENT")
                .jsonPath("$.followUps[0].itemVersion")
                .isEqualTo(Objects.requireNonNull(next.getRevision()))
                .jsonPath("$.followUps[0].problemId")
                .doesNotExist()
                .jsonPath("$.followUps[0].reviewedHead")
                .doesNotExist();
        marks.create(ws, next.getId(), CheckMarkKind.INCORRECT, scenarioAccountId, "Wrong comparison.");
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
        var check = capturedCheck(CheckOutcome.NOT_MET, at);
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
                .param("review", check.getReviewId())
                .param("item", check.getItemId())
                .param("developer", scenarioAccountId)
                .param("at", Timestamp.from(at))
                .update();
        jdbc.sql("INSERT INTO text_source(id,workspace_id,feedback_id,check_id,person_account_id,ordinal)"
                        + " VALUES(:id,:ws,:feedback,:check,:developer,0)")
                .param("id", UUID.randomUUID())
                .param("ws", ws)
                .param("feedback", feedback)
                .param("check", check.getId())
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
        get("/practices/checks/" + check.getId())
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
        String opened = "/practices/checks/" + check.getId() + "/evidence/";
        get(opened + "HEADER")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.kind")
                .isEqualTo("HEADER")
                .jsonPath("$.source.title")
                .isEqualTo("Standing work")
                .jsonPath("$.version")
                .isEqualTo("b".repeat(40));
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
        assertThat(presentation.boundFeedback(check)).singleElement().satisfies(row -> {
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
        // The developer's own check leaves a withdrawn piece out; the admin's bound read above keeps it.
        get("/practices/checks/" + check.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.feedback.length()")
                .isEqualTo(0);
        var other = data.scenario();
        var foreign = data.check(other, CheckOutcome.MET, Instant.now());
        get("/practices/checks/" + foreign.getId() + "/evidence/HEADER")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.kind")
                .isEqualTo("UNAVAILABLE");
        assertThat(communication.boundFeedback(other.workspace().getId(), check.getId()))
                .isEmpty();
        assertThat(checkFeedback.own(ws, Objects.requireNonNull(other.account().getId()), List.of(check.getId())))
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
        get("/practices/checks/" + check.getId())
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
        var r = data.check(other, CheckOutcome.MET, Instant.now());
        get("/practices/checks/" + r.getId()).expectStatus().isNotFound().expectBody(Void.class);
    }

    @Test
    void anotherDevelopersResultIsNotVisible() {
        var r = data.check(scenario, CheckOutcome.MET, Instant.now());
        var other = data.member(scenario.workspace().getId());
        http.get()
                .uri(root() + "/practices/checks/" + r.getId())
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + other.getId()))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldListOnlyTheCallersOwnResultsWhenAnotherMemberAsksForTheSameWork() {
        var own = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        var other = data.member(scenario.workspace().getId());
        String byItem = root() + "/practices/checks?itemId=" + own.getItemId();

        get("/practices/checks?itemId=" + own.getItemId())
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
        var own = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        get("/practices/checks?itemId=" + own.getItemId())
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
    void currentAndReplacedResultsRemainInHistory() {
        data.check(scenario, CheckOutcome.MET, Instant.now().minusSeconds(60));
        data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        get("/practices/checks")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(2);
    }

    @Test
    void shouldShowOnlyTheOwnerTheReasonWhileTheIncorrectMarkIsActive() {
        var check = data.operationalCheck(scenario, CheckOutcome.NOT_MET, Instant.now());
        var reason = "The change already has a regression test.";
        var detailPath = "/practices/checks/" + check.getId();
        var marksPath = root() + "/practices/reviews/checks/" + check.getId() + "/marks";
        var created = http.post()
                .uri(marksPath)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .bodyValue(Map.of("kind", "INCORRECT", "reason", reason))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(CheckMarkDTO.class)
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
                .bodyValue(Map.of("reason", "The mark was applied to the wrong check."))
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
                .uri(root() + "/practices/checks")
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }
}
