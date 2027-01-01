package de.tum.cit.aet.hephaestus.reviews.result;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.ai.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.mentoring.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.together.People;
import de.tum.cit.aet.hephaestus.mentoring.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.together.Sessions;
import de.tum.cit.aet.hephaestus.mentoring.together.TogetherCalls;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.review.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.contract.OpenableItems;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** What each member reads of the results on one pull request, through the real access of its repository. */
class ResultReadersIntegrationTest extends BaseIntegrationTest {
    /** Without the receipt of its capture a result shows no words. */
    private static final HistoryCustody CAPTURED = new HistoryCustody(true, false, List.of(), List.of(), List.of());

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ResultReaders readers;

    @Autowired
    AssessmentPort mentor;

    @Autowired
    ItemPlans plans;

    @Autowired
    TogetherCalls together;

    Scenario scenario;
    long workspace;
    long colleague;

    @BeforeEach
    void aPullRequestThatEachMemberMayOpen(@Autowired MonitoredPullRequestData monitored) {
        scenario = monitored.of(data.scenario());
        workspace = scenario.workspace().getId();
        colleague = Objects.requireNonNull(data.member(workspace).getId());
        assertThat(jdbc.sql("""
                UPDATE github.connected_repository SET visibility_class = 'WORKSPACE', proof_state = 'PROVEN',
                    proof_reason = 'PUBLIC_ON_PROVIDER', repository_visibility_confirmed_at = statement_timestamp(),
                    public_observation_at = statement_timestamp(), %s
                WHERE workspace_id = :ws
                """.formatted(WITH_CURRENT_ACCESS))
                        .param("ws", workspace)
                        .update())
                .isOne();
    }

    @Test
    void shouldShowAColleagueAResultAboutTheWorkUntilTheirAccessEnds() {
        var result = aboutTheWork();
        detail(colleague, result.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.summary")
                .isEqualTo("Recorded result")
                .jsonPath("$.evidence.citations[0].quote")
                .isEqualTo("changed();")
                .jsonPath("$.evidence.citations[0].hidden")
                .isEmpty()
                .jsonPath("$.followUps")
                .isEmpty()
                .jsonPath("$.feedback")
                .isEmpty();
        closeTheRepository();
        assertThat(refusal(colleague, result.getId())).isEqualTo(refusal(colleague, UUID.randomUUID()));
    }

    @Test
    void shouldHideAResultWithoutAPersonWhenThePracticeIsAboutARoleOrItsFeedbackWasOff() {
        var result = aboutTheWork();
        practiceOf(result, "'AUTHOR'", "'AUTOMATIC'");
        detail(colleague, result.getId()).expectStatus().isNotFound().expectBody(Void.class);
        practiceOf(result, "NULL", "'OFF'");
        detail(colleague, result.getId()).expectStatus().isNotFound().expectBody(Void.class);
        practiceOf(result, "NULL", "NULL");
        detail(colleague, result.getId()).expectStatus().isNotFound().expectBody(Void.class);
    }

    @Test
    void shouldHideAResultAboutAPersonFromColleaguesAlsoInTheCountsOfTheSameWork() {
        var personal = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        detail(colleague, personal.getId()).expectStatus().isNotFound().expectBody(Void.class);
        long item = personal.getItemId();
        assertThat(readers.onItems(workspace, colleague, List.of(item))).isEmpty();
        assertThat(readers.onItems(workspace, account(), List.of(item)).get(item))
                .extracting(Result::getId)
                .containsExactly(personal.getId());
        var aboutWork = aboutTheWork();
        assertThat(readers.onItems(workspace, colleague, List.of(item)).get(item))
                .extracting(Result::getId)
                .containsExactly(aboutWork.getId());
        closeTheRepository();
        assertThat(readers.onItems(workspace, colleague, List.of(item))).isEmpty();
    }

    @Test
    void shouldIgnoreAPersonThatAColleagueNamesInTheListOfResults() {
        var personal = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        for (String person : List.of("person", "developerId", "aboutAccountId"))
            get(colleague, "/practices/results?" + person + "=" + account() + "&itemId=" + personal.getItemId())
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.totalElements")
                    .isEqualTo(0);
    }

    @Test
    void shouldHideAResultAboutTheWorkFromAnotherWorkspace() {
        var result = aboutTheWork();
        var other = data.scenario();
        http.get()
                .uri("/workspaces/" + other.workspace().getWorkspaceSlug() + "/practices/results/" + result.getId())
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(other)))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldKeepTheResultAndHideItsQuotesWhenItsPersonOrAnAdminLosesAccess() {
        var at = Instant.now();
        var result = data.operationalResultWithCustody(scenario, ResultOutcome.NOT_MET, at, at, "version-1", CAPTURED);
        for (String path : List.of("/practices/results/", "/practices/reviews/results/")) {
            get(account(), path + result.getId())
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.evidence.citations[0].quote")
                    .isEqualTo("changed();")
                    .jsonPath("$.problems[0].citations[0].quote")
                    .isEqualTo("changed();");
        }
        closeTheRepository();
        for (String path : List.of("/practices/results/", "/practices/reviews/results/")) {
            get(account(), path + result.getId())
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.summary")
                    .isEqualTo("Recorded result")
                    .jsonPath("$.problems[0].summary")
                    .isEqualTo("A recorded problem")
                    .jsonPath("$.evidence.citations[0].quote")
                    .isEmpty()
                    .jsonPath("$.evidence.citations[0].path")
                    .isEqualTo("src/Main.java")
                    .jsonPath("$.evidence.citations[0].hidden.url")
                    .value(url -> assertThat(url.toString()).endsWith("/pull/1"))
                    .jsonPath("$.problems[0].citations[0].quote")
                    .isEmpty();
        }
    }

    @Test
    void shouldKeepAnObservationForTheMentorAndHideItsWorkWhenItsPersonLosesAccess() {
        var at = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var result = data.resultWithCustody(scenario, ResultOutcome.NOT_MET, at, at, "version-1", CAPTURED);
        assertThat(observation(result)).satisfies(open -> {
            assertThat(open.itemId()).isEqualTo(result.getItemId());
            assertThat(open.revision()).isEqualTo("version-1");
            assertThat(open.work()).isNotNull();
        });
        assertThat(mentor.quotedObservation(workspace, account(), result.getId()))
                .hasValueSatisfying(
                        open -> assertThat(String.valueOf(open.evidence())).contains("changed();"));
        closeTheRepository();
        assertThat(List.of(
                        observation(result),
                        mentor.quotedObservation(workspace, account(), result.getId())
                                .orElseThrow()))
                .allSatisfy(closed -> {
                    assertThat(closed.resultId()).isEqualTo(result.getId());
                    assertThat(closed.outcome()).isEqualTo(ResultOutcome.NOT_MET);
                    assertThat(closed.recordedAt()).isEqualTo(at);
                    assertThat(closed.itemId()).isNull();
                    assertThat(closed.revision()).isNull();
                    assertThat(closed.work()).isNull();
                    assertThat(String.valueOf(closed.evidence())).doesNotContain("changed();");
                    assertThat(closed.example()).isNull();
                });
    }

    @Test
    void shouldGiveTheWordsOfATakenFindingOnlyToTheMentorOfItsPersonWhileTheyAreAMember() {
        var at = Instant.now();
        var result = data.resultWithCustody(scenario, ResultOutcome.NOT_MET, at, at, "version-1", CAPTURED);
        UUID problem = jdbc.sql("SELECT problem_id FROM sighting WHERE workspace_id = :ws AND result_id = :result")
                .param("ws", workspace)
                .param("result", result.getId())
                .query(UUID.class)
                .single();
        plans.reviewCompleted(
                workspace,
                result.getItemId(),
                "review-1",
                "version-1",
                List.of(new ItemPlans.Result(
                        problem,
                        List.of(People.person(account()), People.person(colleague)),
                        true,
                        false,
                        true,
                        null,
                        null)));

        assertThat(evidence(account(), result, problem)).singleElement().satisfies(one -> {
            assertThat(one.path("entry").asString())
                    .isEqualTo(new EntryKey(problem, People.person(account()), Place.PRIVATE).text());
            assertThat(one.path("text").asString()).isEqualTo("A recorded problem");
            assertThat(one.path("problem").path("id").asString()).isEqualTo(problem.toString());
            assertThat(one.path("sources").path(0).path("id").asString()).isEqualTo(Long.toString(result.getItemId()));
        });
        assertThat(evidence(colleague, result, problem)).isEmpty();
        jdbc.sql("UPDATE membership SET left_at = now() WHERE workspace_id = :ws AND account_id = :account")
                .param("ws", workspace)
                .param("account", account())
                .update();
        assertThat(evidence(account(), result, problem)).isEmpty();
    }

    /** Takes the person's private entry as their Mentor. The same token gives the same answer again. */
    private JsonNode evidence(long person, Result result, UUID problem) {
        String session = Sessions.personal(workspace, person);
        var request = JsonNodeFactory.instance
                .objectNode()
                .put("item", Long.toString(result.getItemId()))
                .put("mentor", session)
                .put("token", "turn-" + person);
        request.putArray("entries").add(new EntryKey(problem, People.person(person), Place.PRIVATE).text());
        JsonNode taken = together.call(workspace, session, "take", "turn-" + person, request, null);
        assertThat(taken.path("ok").asBoolean()).isTrue();
        return taken.path("evidence");
    }

    @Test
    void shouldOpenSubmittedWorkOnlyForItsSenderUntilItExpires(
            @Autowired BoardStorageData boards, @Autowired OpenableItems work) {
        var board = boards.review(data.onOtherWork(scenario), account(), "A submitted board", Instant.now());
        var item = List.of(board.itemId());
        assertThat(work.open(workspace, account(), item).items()).containsExactly(board.itemId());
        assertThat(work.open(workspace, colleague, item).items()).isEmpty();
        boards.expire(board.versionId());
        assertThat(work.open(workspace, account(), item).items()).isEmpty();
    }

    private AssessmentPort.Observation observation(Result result) {
        return mentor.observations(workspace, account(), Instant.EPOCH, 10).entries().stream()
                .filter(entry -> entry.resultId().equals(result.getId()))
                .findFirst()
                .orElseThrow();
    }

    private Result aboutTheWork() {
        var result = data.resultWithoutPerson(scenario, ResultOutcome.NOT_MET, Instant.now(), CAPTURED);
        practiceOf(result, "NULL", "'AUTOMATIC'");
        return result;
    }

    private void practiceOf(Result result, String about, String mode) {
        assertThat(jdbc.sql("UPDATE review_practice SET about = " + about + ", sealed_feedback_mode = " + mode
                                + " WHERE workspace_id = :ws AND review_id = :review")
                        .param("ws", workspace)
                        .param("review", result.getReviewId())
                        .update())
                .isOne();
    }

    private void closeTheRepository() {
        assertThat(jdbc.sql(
                                "UPDATE github.connected_repository SET visibility_class = 'RESTRICTED', proof_state = 'PENDING',"
                                        + " proof_reason = 'LISTING_INCOMPLETE', repository_visibility_confirmed_at = NULL,"
                                        + " public_observation_at = NULL WHERE workspace_id = :ws")
                        .param("ws", workspace)
                        .update())
                .isOne();
    }

    private long account() {
        return Objects.requireNonNull(scenario.account().getId());
    }

    private String refusal(long account, UUID result) {
        var problem = detail(account, result)
                .expectStatus()
                .isNotFound()
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody();
        return Objects.requireNonNull(Objects.requireNonNull(problem).getDetail())
                .replace(result.toString(), "ID");
    }

    private WebTestClient.ResponseSpec detail(long account, UUID result) {
        return get(account, "/practices/results/" + result);
    }

    private WebTestClient.ResponseSpec get(long account, String path) {
        return http.get()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + path)
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + account))
                .exchange();
    }
}
