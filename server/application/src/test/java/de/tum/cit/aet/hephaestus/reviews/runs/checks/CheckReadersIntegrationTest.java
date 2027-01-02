package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.ai.models.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.OpenableItems;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.People;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.TogetherCalls;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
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

/** What each member reads of the checks on one pull request, through the real access of its repository. */
class CheckReadersIntegrationTest extends BaseIntegrationTest implements ServiceWorkspace {
    /** Without the receipt of its capture a check shows no words. */
    private static final HistoryCustody CAPTURED = new HistoryCustody(true, false, List.of(), List.of(), List.of());

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    @Autowired
    @FixtureSql.Rows
    JdbcClient jdbc;

    @Autowired
    CheckReaders readers;

    @Autowired
    AssessmentPort personal;

    @Autowired
    ItemPlans plans;

    @Autowired
    TogetherCalls together;

    Scenario scenario;
    long workspace;
    long colleague;

    @Override
    public long serviceWorkspaceId() {
        return workspace;
    }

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
        var check = aboutTheWork();
        detail(colleague, check.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.summary")
                .isEqualTo("Recorded check")
                .jsonPath("$.evidence.citations[0].quote")
                .isEqualTo("changed();")
                .jsonPath("$.evidence.citations[0].hidden")
                .isEmpty()
                .jsonPath("$.followUps")
                .isEmpty()
                .jsonPath("$.feedback")
                .isEmpty();
        closeTheRepository();
        assertThat(refusal(colleague, check.getId())).isEqualTo(refusal(colleague, UUID.randomUUID()));
    }

    @Test
    void shouldHideAResultWithoutAPersonWhenThePracticeIsAboutARoleOrItsFeedbackWasOff() {
        var check = aboutTheWork();
        practiceOf(check, "'AUTHOR'", "'AUTOMATIC'");
        detail(colleague, check.getId()).expectStatus().isNotFound().expectBody(Void.class);
        practiceOf(check, "NULL", "'OFF'");
        detail(colleague, check.getId()).expectStatus().isNotFound().expectBody(Void.class);
        practiceOf(check, "NULL", "NULL");
        detail(colleague, check.getId()).expectStatus().isNotFound().expectBody(Void.class);
    }

    @Test
    void shouldHideAResultAboutAPersonFromColleaguesAlsoInTheCountsOfTheSameWork() {
        var personal = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        detail(colleague, personal.getId()).expectStatus().isNotFound().expectBody(Void.class);
        long item = personal.getItemId();
        assertThat(readers.onItems(workspace, colleague, List.of(item))).isEmpty();
        assertThat(readers.onItems(workspace, account(), List.of(item)).get(item))
                .extracting(ReviewCheck::getId)
                .containsExactly(personal.getId());
        var aboutWork = aboutTheWork();
        assertThat(readers.onItems(workspace, colleague, List.of(item)).get(item))
                .extracting(ReviewCheck::getId)
                .containsExactly(aboutWork.getId());
        closeTheRepository();
        assertThat(readers.onItems(workspace, colleague, List.of(item))).isEmpty();
    }

    @Test
    void shouldIgnoreAPersonThatAColleagueNamesInTheListOfChecks() {
        var personal = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        for (String person : List.of("person", "developerId", "aboutAccountId"))
            get(colleague, "/practices/checks?" + person + "=" + account() + "&itemId=" + personal.getItemId())
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.totalElements")
                    .isEqualTo(0);
    }

    @Test
    void shouldHideAResultAboutTheWorkFromAnotherWorkspace() {
        var check = aboutTheWork();
        var other = fixtureSql.anotherCaller(data::scenario);
        http.get()
                .uri("/workspaces/" + other.workspace().getWorkspaceSlug() + "/practices/checks/" + check.getId())
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(other)))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldKeepTheResultAndHideItsQuotesWhenItsPersonOrAnAdminLosesAccess() {
        var at = Instant.now();
        var check = data.operationalResultWithCustody(scenario, CheckOutcome.NOT_MET, at, at, "version-1", CAPTURED);
        for (String path : List.of("/practices/checks/", "/practices/reviews/checks/")) {
            get(account(), path + check.getId())
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.evidence.citations[0].quote")
                    .isEqualTo("changed();")
                    .jsonPath("$.problems[0].citations[0].quote")
                    .isEqualTo("changed();");
        }
        closeTheRepository();
        for (String path : List.of("/practices/checks/", "/practices/reviews/checks/")) {
            get(account(), path + check.getId())
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.summary")
                    .isEqualTo("Recorded check")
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
    void shouldKeepAnCheckForTheMentorAndHideItsWorkWhenItsPersonLosesAccess() {
        var at = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var check = data.checkWithCustody(scenario, CheckOutcome.NOT_MET, at, at, "version-1", CAPTURED);
        assertThat(check(check)).satisfies(open -> {
            assertThat(open.itemId()).isEqualTo(check.getItemId());
            assertThat(open.revision()).isEqualTo("version-1");
            assertThat(open.work()).isNotNull();
        });
        assertThat(personal.quotedCheck(workspace, account(), check.getId()))
                .hasValueSatisfying(
                        open -> assertThat(String.valueOf(open.evidence())).contains("changed();"));
        closeTheRepository();
        assertThat(List.of(
                        check(check),
                        personal.quotedCheck(workspace, account(), check.getId())
                                .orElseThrow()))
                .allSatisfy(closed -> {
                    assertThat(closed.checkId()).isEqualTo(check.getId());
                    assertThat(closed.outcome()).isEqualTo(CheckOutcome.NOT_MET);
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
        var check = data.checkWithCustody(scenario, CheckOutcome.NOT_MET, at, at, "version-1", CAPTURED);
        UUID problem = jdbc.sql("SELECT problem_id FROM finding WHERE workspace_id = :ws AND check_id = :check")
                .param("ws", workspace)
                .param("check", check.getId())
                .query(UUID.class)
                .single();
        plans.reviewCompleted(
                workspace,
                check.getItemId(),
                "review-1",
                "version-1",
                List.of(new ItemPlans.ProblemUpdate(
                        problem,
                        List.of(People.person(account()), People.person(colleague)),
                        true,
                        false,
                        true,
                        null,
                        null)));

        assertThat(evidence(account(), check, problem)).singleElement().satisfies(one -> {
            assertThat(one.path("entry").asString())
                    .isEqualTo(new EntryKey(problem, People.person(account()), Place.PRIVATE).text());
            assertThat(one.path("text").asString()).isEqualTo("A recorded problem");
            assertThat(one.path("problem").path("id").asString()).isEqualTo(problem.toString());
            assertThat(one.path("sources").path(0).path("id").asString()).isEqualTo(Long.toString(check.getItemId()));
        });
        assertThat(evidence(colleague, check, problem)).isEmpty();
        jdbc.sql("UPDATE membership SET left_at = now() WHERE workspace_id = :ws AND account_id = :account")
                .param("ws", workspace)
                .param("account", account())
                .update();
        assertThat(evidence(account(), check, problem)).isEmpty();
    }

    /** Takes the person's private entry as Hephaestus. The same token gives the same answer again. */
    private JsonNode evidence(long person, ReviewCheck check, UUID problem) {
        String session = Sessions.personal(workspace, person);
        var request = JsonNodeFactory.instance
                .objectNode()
                .put("item", Long.toString(check.getItemId()))
                .put("personal", session)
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

    private AssessmentPort.Check check(ReviewCheck check) {
        return personal.checks(workspace, account(), Instant.EPOCH, 10).entries().stream()
                .filter(entry -> entry.checkId().equals(check.getId()))
                .findFirst()
                .orElseThrow();
    }

    private ReviewCheck aboutTheWork() {
        var check = data.checkWithoutPerson(scenario, CheckOutcome.NOT_MET, Instant.now(), CAPTURED);
        practiceOf(check, "NULL", "'AUTOMATIC'");
        return check;
    }

    private void practiceOf(ReviewCheck check, String about, String mode) {
        assertThat(jdbc.sql("UPDATE review_practice SET about = " + about + ", sealed_feedback_mode = " + mode
                                + " WHERE workspace_id = :ws AND review_id = :review")
                        .param("ws", workspace)
                        .param("review", check.getReviewId())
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

    private String refusal(long account, UUID check) {
        var problem = detail(account, check)
                .expectStatus()
                .isNotFound()
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody();
        return Objects.requireNonNull(Objects.requireNonNull(problem).getDetail())
                .replace(check.toString(), "ID");
    }

    private WebTestClient.ResponseSpec detail(long account, UUID check) {
        return get(account, "/practices/checks/" + check);
    }

    private WebTestClient.ResponseSpec get(long account, String path) {
        return http.get()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + path)
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + account))
                .exchange();
    }
}
