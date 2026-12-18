package de.tum.cit.aet.hephaestus.practices.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agent.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.mcp.McpTool;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.practices.mcp.McpTrialFixtures;
import de.tum.cit.aet.hephaestus.practices.profile.ProfileOverviewRepository;
import de.tum.cit.aet.hephaestus.practices.result.ResultRetentionService;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.practices.review.admission.QuestionAnswer;
import de.tum.cit.aet.hephaestus.practices.review.dto.TrialAnswerCitationDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.TrialCitationDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.TrialDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.TrialQuestionAnswerDTO;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceContextHolder;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class PracticeTrialControllerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    WebTestClient http;

    @Autowired
    ProfileOverviewRepository profiles;

    @Autowired
    ResultRetentionService retention;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PracticeTrialService trials;

    @Autowired
    AccountRepository accounts;

    @Autowired
    MembershipService memberships;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    List<McpTool> tools;

    // The scenario's work has no pull request rows behind it; McpWriteToolsIntegrationTest reads trials of monitored
    // work through the real source check.
    @MockitoBean
    ScmItemSourceAccess source;

    @Autowired
    JsonMapper json;

    Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        when(source.kinds()).thenReturn(Set.of(new ItemKind("scm.pull_request")));
        when(source.permits(any(), any())).thenReturn(true);
        when(source.permits(any(), any(), any())).thenReturn(true);
    }

    @AfterEach
    void clearTheToolContext() {
        WorkspaceContextHolder.clearContext();
        SecurityContextHolder.clearContext();
    }

    /**
     * What a trial of a pull request found follows the same content availability as a review of it, on GitHub and on
     * GitLab, on the web route and in the MCP tool. The account chose Cloud, so the MCP tool shows the quote whenever
     * the content is available.
     */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldShowNothingThatATrialFoundWhileARestrictionCoversThePullRequestAuthor(IdentityProviderType type) {
        String quote = "Closes the cup return issue";
        long workspaceId = scenario.workspace().getId();
        long requester = Objects.requireNonNull(scenario.account().getId());
        choose(requester, AiChoice.CLOUD);
        var author = data.pullRequestAuthor(scenario, type);
        UUID trial = admissions.completedTrial(scenario, quote);
        UUID runningTrial = admissions.runningTrial(scenario, quote);
        assertThat(quotes(getTrial(trial))).containsExactly(quote);
        assertThat(mcpTrial(trial).path("outcome").asString()).isEqualTo("NOT_MET");
        assertThat(mcpQuotes(trial)).containsExactly(quote);

        UUID restriction = databaseTestUtils.erase(author.providerId(), author.userKey(), "");

        var withheld = getTrial(trial);
        assertThat(withheld.outcome()).isNull();
        assertThat(withheld.outcomeRemoved()).isTrue();
        assertThat(trials.forClient(workspaceId, trial, requester).mayReadDetail())
                .isFalse();
        var withheldOverMcp = mcpTrial(trial);
        assertThat(withheldOverMcp.path("outcome").isNull()).isTrue();
        assertThat(withheldOverMcp.path("outcomeRemoved").asBoolean()).isTrue();
        assertThat(withheldOverMcp.path("detailWithheld").asBoolean()).isFalse();
        assertThat(withheldOverMcp.toString()).doesNotContain(quote);
        // Admission stores a running trial's outcome before the trial ends, so a running trial has nothing removed yet.
        var running = mcpTrial(runningTrial);
        assertThat(running.path("outcome").isNull()).isTrue();
        assertThat(running.path("outcomeRemoved").asBoolean()).isFalse();
        assertThat(running.toString()).doesNotContain(quote);

        jdbc.update("DELETE FROM identity_restriction WHERE id = ?", restriction);

        assertThat(quotes(getTrial(trial))).containsExactly(quote);
        assertThat(mcpTrial(trial).path("outcome").asString()).isEqualTo("NOT_MET");
        assertThat(mcpQuotes(trial)).containsExactly(quote);
    }

    /**
     * An erasure request that froze the trial's review job withholds what the trial found, on the web route and in the
     * MCP tool, as it withholds a review result of that job. The trial shows it again once the request ends.
     */
    @Test
    void shouldShowNothingThatATrialFoundWhileAnErasureFreezesItsJob() {
        String quote = "Closes the cup return issue";
        long requester = Objects.requireNonNull(scenario.account().getId());
        choose(requester, AiChoice.CLOUD);
        UUID trial = admissions.completedTrial(scenario, quote);
        assertThat(quotes(getTrial(trial))).containsExactly(quote);
        UUID job = Objects.requireNonNull(
                jdbc.queryForObject("SELECT job_id FROM review_item WHERE review_id = ?", UUID.class, trial));
        UUID request = freeze("review_job", job, "ERASING");

        var withheld = getTrial(trial);
        assertThat(withheld.outcome()).isNull();
        assertThat(withheld.outcomeRemoved()).isTrue();
        var overMcp = mcpTrial(trial);
        assertThat(overMcp.path("outcome").isNull()).isTrue();
        assertThat(overMcp.path("outcomeRemoved").asBoolean()).isTrue();
        assertThat(overMcp.toString()).doesNotContain(quote);

        jdbc.update("UPDATE person_data_request SET state = 'COMPLETE' WHERE id = ?", request);

        assertThat(quotes(getTrial(trial))).containsExactly(quote);
    }

    /**
     * An erasure that froze the trial's report withholds what the trial found, even after retention deleted the trial's
     * review job and so cleared the members' job ids, also while the erasure stopped and waits to resume. Another trial
     * of the same person's work shows its outcome. The trial shows it again once the request ends.
     */
    @ParameterizedTest
    @ValueSource(strings = {"ERASING", "FAILED"})
    void shouldShowNothingThatATrialFoundWhileAnErasureFreezesItsReportAfterItsJobIsGone(String state) {
        String quote = "Closes the cup return issue";
        long requester = Objects.requireNonNull(scenario.account().getId());
        choose(requester, AiChoice.CLOUD);
        UUID trial = admissions.completedTrial(scenario, quote);
        UUID other = admissions.completedTrial(scenario, quote);
        assertThat(jdbc.update("UPDATE review_item SET job_id = NULL WHERE review_id = ?", trial))
                .isOne();
        assertThat(quotes(getTrial(trial))).containsExactly(quote);
        UUID request = freeze("trial", trial, state);

        assertThat(quotes(getTrial(other))).containsExactly(quote);
        assertThat(mcpQuotes(other)).containsExactly(quote);

        var withheld = getTrial(trial);
        assertThat(withheld.outcome()).isNull();
        assertThat(withheld.outcomeRemoved()).isTrue();
        var overMcp = mcpTrial(trial);
        assertThat(overMcp.path("outcome").isNull()).isTrue();
        assertThat(overMcp.path("outcomeRemoved").asBoolean()).isTrue();
        assertThat(overMcp.toString()).doesNotContain(quote);

        jdbc.update("UPDATE person_data_request SET state = 'COMPLETE' WHERE id = ?", request);

        assertThat(quotes(getTrial(trial))).containsExactly(quote);
    }

    /**
     * An erasure request whose selection froze the row {@code id} of {@code store}: one that runs, or one that stopped
     * and waits to resume ({@code FAILED}).
     */
    private UUID freeze(String store, UUID id, String state) {
        UUID request = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO person_data_request(id, state, created_at, expires_at, version, selections_json,"
                        + " counts_json, completed_json) VALUES (?, 'ERASING', now(), now() + interval '1 day', 0, ?,"
                        + " '{}', '{}')",
                request,
                "{\"" + store + "\":{\"rows\":[{\"columns\":{\"id\":\"" + id + "\"}}]}}");
        if (state.equals("FAILED"))
            jdbc.update(
                    "UPDATE person_data_request SET state = 'FAILED', failure_code = 'STORE_ERASURE_FAILED' WHERE id = ?",
                    request);
        return request;
    }

    private static List<String> quotes(TrialDTO trial) {
        return Objects.requireNonNull(trial.outcome()).citations().stream()
                .map(TrialCitationDTO::quote)
                .toList();
    }

    private List<String> mcpQuotes(UUID trial) {
        return mcpTrial(trial)
                .path("citations")
                .valueStream()
                .map(citation -> citation.path("untrustedWorkText").asString())
                .toList();
    }

    /** The trial as the trial tools return it to the admin who started it, with its null fields. */
    private JsonNode mcpTrial(UUID trial) {
        return McpTrialFixtures.response(
                json,
                trials.forClient(
                        scenario.workspace().getId(),
                        trial,
                        Objects.requireNonNull(scenario.account().getId())));
    }

    String root() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practice-trials";
    }

    WebTestClient.ResponseSpec start(String token, Map<String, String> body) {
        return http.post()
                .uri(root())
                .headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    Map<String, String> trialOfScenario() {
        return Map.of(
                "practiceSlug",
                scenario.practice().getSlug(),
                "itemId",
                scenario.item().getId().toString());
    }

    @Test
    void shouldRefuseATrialToAMemberWhoIsNoAdmin() {
        var member = data.member(scenario.workspace().getId());
        start("mock-jwt-member-" + member.getId(), trialOfScenario())
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    void shouldRefuseATrialThatNamesTheItemTwiceOrNotAtAll() {
        start(
                        ReviewIntegrationData.memberToken(scenario),
                        Map.of(
                                "practiceSlug", scenario.practice().getSlug(),
                                "itemId", scenario.item().getId().toString(),
                                "itemUrl", "https://github.com/acme/app/pull/1"))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        start(
                        ReviewIntegrationData.memberToken(scenario),
                        Map.of("practiceSlug", scenario.practice().getSlug()))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    @Test
    void shouldAnswerNotFoundForAPracticeThatTheWorkspaceLacks() {
        start(
                        ReviewIntegrationData.memberToken(scenario),
                        Map.of(
                                "practiceSlug",
                                "no-such-practice",
                                "itemId",
                                scenario.item().getId().toString()))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldRefuseAnotherTrialWhileOneIsActive() {
        admissions.pending(scenario, Instant.now(), null, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL);
        start(ReviewIntegrationData.memberToken(scenario), trialOfScenario())
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("Another trial is still running in this workspace. Try again when it ends.");
    }

    @Test
    void shouldNotShowARunningTrialOnTheDevelopersPracticePage() {
        long developer = Objects.requireNonNull(scenario.account().getId());
        var trial = admissions.pending(
                scenario, Instant.now(), developer, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL);
        assertThat(profiles.activeReview(scenario.workspace().getId(), developer))
                .isEmpty();
        var request = admissions.pending(scenario, Instant.now(), developer);
        assertThat(profiles.activeReview(scenario.workspace().getId(), developer))
                .hasValueSatisfying(active -> assertThat(active.getReviewId())
                        .isEqualTo(request.review().getId())
                        .isNotEqualTo(trial.review().getId()));
    }

    @Test
    void shouldClearTheReportOfATrialThatEndedBeforeItsRetention() {
        var expired = endedTrial(Instant.now().minus(Duration.ofDays(31)));
        var recent = endedTrial(Instant.now().minus(Duration.ofDays(1)));

        ScheduledLocks.free(jdbc, ResultRetentionService.class, "purge");
        retention.purge();

        assertThat(getTrial(expired).outcomeRemoved()).isTrue();
        assertThat(jdbc.queryForObject("SELECT report IS NULL FROM review WHERE id=?", Boolean.class, expired))
                .isTrue();
        assertThat(getTrial(recent).outcomeRemoved()).isFalse();
        assertThat(jdbc.queryForObject("SELECT report IS NULL FROM review WHERE id=?", Boolean.class, recent))
                .isFalse();
    }

    @Test
    void shouldReadTheAnswersOfATrialAndNoneFromAReportOfTheFirstVersion() {
        var first = endedTrial(Instant.now().minus(Duration.ofDays(1)));
        assertThat(getTrial(first).questions()).isEmpty();

        var answers = """
                "questions":[{"practiceId":%d,"itemId":%d,"answers":[
                 {"key":"names-goal","answer":"YES","summary":"The description names the goal.","nextStep":null,
                  "citations":[{"path":"work/context/description.md","side":null,"startLine":1,"endLine":2}],
                  "corrected":false,"refused":null},
                 {"key":"names-risk","answer":null,"summary":null,"nextStep":null,"citations":[],
                  "corrected":true,"refused":"EVIDENCE"}]}]
                """.formatted(scenario.practice().getId(), scenario.item().getId());
        // The answers go out only with an outcome: without one, they stay out.
        var withoutOutcome = endedTrial(
                Instant.now().minus(Duration.ofDays(1)),
                trial -> "{\"schemaVersion\":2,\"candidates\":[]," + answers + "}");
        assertThat(getTrial(withoutOutcome).questions()).isEmpty();

        var answered = endedTrial(
                Instant.now().minus(Duration.ofDays(1)),
                trial -> "{\"schemaVersion\":2,\"candidates\":["
                        + mapper.writeValueAsString(admissions.candidate(trial, ResultOutcome.NOT_MET))
                        + "],"
                        + answers
                        + "}");

        var read = getTrial(answered);

        assertThat(read.questions())
                .extracting(
                        TrialQuestionAnswerDTO::key,
                        TrialQuestionAnswerDTO::answer,
                        TrialQuestionAnswerDTO::corrected,
                        TrialQuestionAnswerDTO::refused)
                .containsExactly(
                        tuple("names-goal", QuestionAnswer.Answer.YES, false, null),
                        tuple("names-risk", null, true, QuestionAnswer.Check.EVIDENCE));
        assertThat(read.questions().getFirst().citations())
                .containsExactly(new TrialAnswerCitationDTO("work/context/description.md", null, 1, 2));
    }

    private UUID endedTrial(Instant endedAt) {
        return endedTrial(endedAt, trial -> "{\"schemaVersion\":1,\"candidates\":[]}");
    }

    private UUID endedTrial(Instant endedAt, Function<ReviewAdmissionData.Pending, String> report) {
        var trial = admissions.pending(
                scenario, Instant.now(), null, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL);
        UUID id = trial.review().getId();
        jdbc.update("UPDATE review_item SET state='TRIED' WHERE review_id=?", id);
        jdbc.update(
                "UPDATE review SET status='COMPLETE',completed_at=?,report=CAST(? AS jsonb) WHERE id=?",
                Timestamp.from(endedAt),
                report.apply(trial),
                id);
        return id;
    }

    private TrialDTO getTrial(UUID id) {
        return Objects.requireNonNull(http.get()
                .uri(root() + "/" + id)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(TrialDTO.class)
                .returnResult()
                .getResponseBody());
    }

    @Test
    void shouldReadATrialAndNotAReviewOfAnotherOrigin() {
        var trial = admissions.pending(
                scenario, Instant.now(), null, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL);
        var read = http.get()
                .uri(root() + "/" + trial.review().getId())
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(TrialDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(read).isNotNull();
        assertThat(read.status()).isEqualTo(ReviewStatus.RUNNING);
        assertThat(read.practiceSlug()).isEqualTo(scenario.practice().getSlug());
        assertThat(read.itemId()).isEqualTo(scenario.item().getId().toString());
        assertThat(read.outcome()).isNull();

        var request = admissions.pending(scenario, Instant.now(), null);
        http.get()
                .uri(root() + "/" + request.review().getId())
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    /**
     * ADR 0110, update of 2026-11-16: an admin's MCP client reads the problems and citations only of work whose people
     * chose Cloud, and only of a trial that the admin started.
     */
    @Test
    void shouldLetAnMcpClientReadTheDetailOnlyOfItsOwnTrialOfWorkWhosePeopleChoseCloud() {
        long developer = Objects.requireNonNull(scenario.account().getId());
        long requester = developer;
        long workspaceId = scenario.workspace().getId();
        UUID trial = admissions.completedTrial(scenario, "Closes the cup return issue");

        choose(developer, AiChoice.IN_HOUSE_ONLY);
        assertThat(trials.forClient(workspaceId, trial, requester).mayReadDetail())
                .isFalse();

        choose(developer, AiChoice.CLOUD);
        var shown = trials.forClient(workspaceId, trial, requester);
        assertThat(shown.mayReadDetail()).isTrue();
        assertThat(shown.trial().outcome()).isNotNull();
        // Only an active or unclaimed account chose something that still counts. The source check permits the work
        // here, so the outcome stays and only the detail follows the account.
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", developer);
        var blocked = trials.forClient(workspaceId, trial, requester);
        assertThat(blocked.mayReadDetail()).isFalse();
        assertThat(blocked.trial().outcome()).isNotNull();
        jdbc.update("UPDATE account SET status = 'UNCLAIMED' WHERE id = ?", developer);
        assertThat(trials.forClient(workspaceId, trial, requester).mayReadDetail())
                .isTrue();
        jdbc.update("UPDATE account SET status = 'ACTIVE' WHERE id = ?", developer);
        // Another admin did not start this trial.
        assertThatThrownBy(() -> trials.forClient(workspaceId, trial, requester + 1))
                .isInstanceOf(EntityNotFoundException.class);
        // A review of another origin is no trial.
        var request = admissions.pending(scenario, Instant.now(), developer);
        assertThatThrownBy(() -> trials.forClient(workspaceId, request.review().getId(), requester))
                .isInstanceOf(EntityNotFoundException.class);

        // Work that the review attributes to nobody, or to an account that is gone, has no one who chose Cloud.
        jdbc.update("UPDATE review_item SET detail = '{\"developerId\": null}' WHERE review_id = ?", trial);
        assertThat(trials.forClient(workspaceId, trial, requester).mayReadDetail())
                .isFalse();
        jdbc.update(
                "UPDATE review_item SET detail = jsonb_build_object('developerId', ?::bigint) WHERE review_id = ?",
                Long.MAX_VALUE,
                trial);
        var gone = trials.forClient(workspaceId, trial, requester);
        assertThat(gone.mayReadDetail()).isFalse();
        assertThat(gone.trial().outcome()).isNotNull();
    }

    /**
     * ADR 0110, update of 2026-12-15: on one person's work, the detail would tell an admin that person's AI choice,
     * which no staff path may show (ADR 0125 decision 1). The admin gets the same answer whatever the person chose.
     */
    @Test
    void shouldGiveTheDetailOfOnePersonsWorkOnlyToThatPerson() {
        long admin = Objects.requireNonNull(scenario.account().getId());
        long person =
                Objects.requireNonNull(data.member(scenario.workspace().getId()).getId());
        long workspaceId = scenario.workspace().getId();
        UUID trial = admissions.completedTrial(scenario, "Closes the cup return issue", person);

        for (var choice : AiChoice.values()) {
            choose(person, choice);
            var read = trials.forClient(workspaceId, trial, admin);
            assertThat(read.mayReadDetail()).as(choice.name()).isFalse();
            assertThat(read.trial().outcome()).as(choice.name()).isNotNull();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/coverage", "/feedback-checks"})
    void shouldAnswerATrialToAnotherAdminAsAnUnknownReview(String path) {
        UUID trial = admissions
                .pending(scenario, Instant.now(), null, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL)
                .review()
                .getId();
        get(reviews() + "/" + trial + path, ReviewIntegrationData.memberToken(scenario))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        String otherAdmin = "mock-jwt-member-" + admin();
        var unknown = notFound(reviews() + "/" + UUID.randomUUID() + path, otherAdmin);
        assertThat(notFound(reviews() + "/" + trial + path, otherAdmin))
                .usingRecursiveComparison()
                // Spring sets the instance to the request path, which contains the queried id; each request
                // has its id.
                .ignoringFields("instance", "properties.requestId")
                .isEqualTo(unknown);
    }

    @Test
    void shouldLeaveATrialOutOfTheLineageThatAnotherAdminReads() {
        UUID trial = admissions
                .pending(scenario, Instant.now(), null, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL)
                .review()
                .getId();
        String item = reviews() + "/lineage?kind=ITEM&itemId=" + scenario.item().getId();
        var started = getJson(item, ReviewIntegrationData.memberToken(scenario));
        assertThat(started.get("nodes").valueStream().map(node -> node.get("id").asString()))
                .contains("review:" + trial);

        String otherAdmin = "mock-jwt-member-" + admin();
        // The item's lineage as it reads with no trial: the item alone.
        ObjectNode withoutTrial = started.deepCopy();
        var nodes = withoutTrial.putArray("nodes");
        started.get("nodes")
                .valueStream()
                .filter(node -> "ITEM".equals(node.get("kind").asString()))
                .forEach(nodes::add);
        withoutTrial.putArray("edges");
        assertThat(getJson(item, otherAdmin)).isEqualTo(withoutTrial);

        var unknown = notFound(reviews() + "/lineage?kind=REVIEW&reviewId=" + UUID.randomUUID(), otherAdmin);
        assertThat(notFound(reviews() + "/lineage?kind=REVIEW&reviewId=" + trial, otherAdmin))
                .usingRecursiveComparison()
                .ignoringFields("instance", "properties.requestId")
                .isEqualTo(unknown);
    }

    /** The MCP review tools answer another admin as the routes do: the trial is not listed and reads as unknown. */
    @Test
    void shouldLeaveATrialOutOfTheReviewToolsForAnotherAdmin() {
        UUID trial = admissions
                .pending(scenario, Instant.now(), null, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL)
                .review()
                .getId();
        Map<String, Object> ofTheItem = Map.of("itemId", scenario.item().getId().toString());
        Map<String, Object> theTrial = Map.of("reviewId", trial.toString());

        asTheToolsCaller(Objects.requireNonNull(scenario.account().getId()));
        var started = listed(ofTheItem);
        assertThat(started).contains(trial.toString());
        // A trial records no result, so the filter by practice does not list it, as list_reviews says.
        assertThat(listed(Map.of("practiceSlug", scenario.practice().getSlug())))
                .doesNotContain(trial.toString());
        assertThat(call("get_review", theTrial).get("id").asString()).isEqualTo(trial.toString());

        asTheToolsCaller(admin());
        assertThat(listed(ofTheItem))
                .isEqualTo(started.stream()
                        .filter(id -> !id.equals(trial.toString()))
                        .toList());
        var unknown = catchThrowable(
                () -> call("get_review", Map.of("reviewId", UUID.randomUUID().toString())));
        assertThat(unknown).isInstanceOf(EntityNotFoundException.class);
        assertThat(catchThrowable(() -> call("get_review", theTrial)))
                .isExactlyInstanceOf(unknown.getClass())
                .hasMessage(unknown.getMessage());
    }

    @Test
    void shouldLeaveATrialOutOfTheItemTraceThatAnotherAdminReads() {
        String path = "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/items/"
                + scenario.item().getId() + "/trace";
        String otherAdmin = "mock-jwt-member-" + admin();
        var withoutTrial = getJson(path, otherAdmin);

        UUID trial = admissions
                .pending(scenario, Instant.now(), null, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL)
                .review()
                .getId();

        assertThat(getJson(path, otherAdmin)).isEqualTo(withoutTrial);
        var requester = getJson(path, ReviewIntegrationData.memberToken(scenario));
        assertThat(requester
                        .get("reviews")
                        .valueStream()
                        .map(review -> review.get("id").asString()))
                .contains(trial.toString());
    }

    @Test
    void shouldLeaveATrialOutOfTheQueueHeadThatAnotherAdminReads() {
        admissions.pending(scenario, Instant.now(), null);
        String path = reviews() + "/queue";
        long otherAdmin = admin();
        String otherToken = "mock-jwt-member-" + otherAdmin;
        var restWithoutTrial = getJson(path, otherToken);
        asTheToolsCaller(otherAdmin);
        var mcpWithoutTrial = (ObjectNode) call("get_review_queue", Map.of());

        UUID trial = admissions
                .pending(scenario, Instant.now(), null, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL)
                .review()
                .getId();

        var rest = getJson(path, otherToken);
        var mcp = call("get_review_queue", Map.of());
        // The workspace total includes the trial. Each snapshot uses its own read time.
        assertThat(rest.get("running").asLong())
                .isEqualTo(restWithoutTrial.get("running").asLong() + 1);
        assertThat(mcp.get("running").asLong())
                .isEqualTo(mcpWithoutTrial.get("running").asLong() + 1);
        restWithoutTrial.set("asOf", rest.get("asOf"));
        restWithoutTrial.set("running", rest.get("running"));
        mcpWithoutTrial.set("asOf", mcp.get("asOf"));
        mcpWithoutTrial.set("running", mcp.get("running"));
        assertThat(rest).isEqualTo(restWithoutTrial);
        assertThat(mcp).isEqualTo(mcpWithoutTrial);

        var requester = getJson(path, ReviewIntegrationData.memberToken(scenario));
        assertThat(requester
                        .get("head")
                        .valueStream()
                        .map(job -> job.get("reviewId").asString()))
                .contains(trial.toString());
        asTheToolsCaller(Objects.requireNonNull(scenario.account().getId()));
        assertThat(call("get_review_queue", Map.of())
                        .get("head")
                        .valueStream()
                        .map(job -> job.get("reviewId").asString()))
                .contains(trial.toString());
    }

    @Test
    void shouldCountAStalledTrialButShowItsWaitOnlyToTheRequester() {
        var trial = admissions.pending(
                scenario, Instant.now(), null, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL);
        RuntimeJobTestData.moveJob(
                jdbc,
                trial.jobId(),
                () -> jdbc.update(
                        "UPDATE review_job SET status='QUEUED', processing_status='NONE', started_at=NULL WHERE id=?",
                        trial.jobId()));
        jdbc.update(
                "UPDATE agent_run SET available_at=? WHERE id=(SELECT run_id FROM review_job WHERE id=?)",
                Timestamp.from(Instant.now().minus(Duration.ofHours(3))),
                trial.jobId());

        long other = admin();
        asTheToolsCaller(other);
        var hidden = stallEvidence(call("get_review_health", Map.of()));
        assertThat(hidden.get("waiting").asLong()).isOne();
        assertThat(hidden.get("oldestWaitSeconds").isNull()).isTrue();
        assertThat(stallEvidence(getJson(reviews() + "/health", "mock-jwt-member-" + other))
                        .get("oldestWaitSeconds")
                        .isNull())
                .isTrue();

        asTheToolsCaller(Objects.requireNonNull(scenario.account().getId()));
        assertThat(stallEvidence(call("get_review_health", Map.of()))
                        .get("oldestWaitSeconds")
                        .asDouble())
                .isGreaterThan(2 * 3600);
    }

    private static JsonNode stallEvidence(JsonNode health) {
        return health.get("problems")
                .valueStream()
                .filter(problem -> problem.get("code").asString().equals("QUEUE_STALLED"))
                .findFirst()
                .orElseThrow()
                .get("evidence");
    }

    /** The context that the MCP endpoint sets for a workspace admin before a tool runs. */
    private void asTheToolsCaller(long accountId) {
        WorkspaceContextHolder.setContext(
                WorkspaceContext.fromWorkspace(scenario.workspace(), Set.of(WorkspaceRole.ADMIN), null));
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("token")
                        .header("alg", "none")
                        .subject(Long.toString(accountId))
                        .build()));
    }

    private JsonNode call(String name, Map<String, Object> arguments) {
        var result = tools.stream()
                .filter(tool -> tool.definition().name().equals(name))
                .findFirst()
                .orElseThrow()
                .call(arguments);
        assertThat(result.isError()).as("the tool's error").isNotEqualTo(true);
        return mapper.valueToTree(result.structuredContent());
    }

    private List<String> listed(Map<String, Object> arguments) {
        return call("list_reviews", arguments)
                .get("reviews")
                .valueStream()
                .map(review -> review.get("id").asString())
                .toList();
    }

    private String reviews() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews";
    }

    private WebTestClient.ResponseSpec get(String uri, String token) {
        return http.get().uri(uri).headers(h -> h.setBearerAuth(token)).exchange();
    }

    private ProblemDetail notFound(String uri, String token) {
        return Objects.requireNonNull(get(uri, token)
                .expectStatus()
                .isNotFound()
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody());
    }

    private ObjectNode getJson(String uri, String token) {
        JsonNode body = mapper.readTree(Objects.requireNonNull(get(uri, token)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody()));
        return (ObjectNode) body;
    }

    private long admin() {
        long id = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Staff", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(scenario.workspace(), id, WorkspaceRole.ADMIN);
        return id;
    }

    private void choose(long accountId, AiChoice choice) {
        jdbc.update("UPDATE account SET ai_choice = ?, ai_choice_at = now() WHERE id = ?", choice.name(), accountId);
    }
}
