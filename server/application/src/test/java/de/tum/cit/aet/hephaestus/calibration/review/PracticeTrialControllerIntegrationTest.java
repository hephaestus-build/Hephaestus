package de.tum.cit.aet.hephaestus.calibration.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.FeedbackRetentionProperties;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialAnswerCitationDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialQuestionAnswerDTO;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeTrialState;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeTrials;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeTrials.Tried;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.profile.ProfileOverviewRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRetentionService;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeTrialProperties;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.TrialReviews;
import de.tum.cit.aet.hephaestus.reviews.review.admission.QuestionAnswer;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanReportRepository;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanReportService;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackErasure;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.AdmittedReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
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
    ApplicationContext beans;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PracticeTrialService trials;

    @Autowired
    PracticeTrials history;

    @Autowired
    AccountRepository accounts;

    @Autowired
    MembershipService memberships;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    List<McpTool> tools;

    @Autowired
    LlmConnectionRepository llmConnections;

    @Autowired
    LlmModelRepository llmModels;

    @Autowired
    LlmModelResolver llmModelResolver;

    @Autowired
    WorkspaceModelAssignmentRepository modelAssignments;

    Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
    }

    @AfterEach
    void clearTheToolContext() {
        WorkspaceContextHolder.clearContext();
        SecurityContextHolder.clearContext();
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
        AdmittedReviewJobFixtures.snapshot(
                scenario.workspace(), llmConnections, llmModels, modelAssignments, llmModelResolver, mapper);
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
        assertThat(profiles.withoutObservations(scenario.workspace().getId(), developer, Instant.EPOCH))
                .isEmpty();
        var request = admissions.pending(scenario, Instant.now(), developer);
        assertThat(profiles.withoutObservations(scenario.workspace().getId(), developer, Instant.EPOCH))
                .hasValueSatisfying(active -> assertThat(active.getReviewId())
                        .isEqualTo(request.review().getId())
                        .isNotEqualTo(trial.review().getId()));
    }

    /**
     * The retention run of this test's workspace. The run of the application takes each workspace, and would also delete
     * the old results and trial reports that a test beside this one still reads.
     */
    private void purge() {
        long workspace = scenario.workspace().getId();
        var reviews = beans.getBean(ReviewRepository.class);
        var ownReviews = mock(ReviewRepository.class, delegatesTo(reviews));
        doAnswer(call -> reviews.workspacesWithExpiredProof(call.getArgument(0), call.getArgument(1)).stream()
                        .filter(id -> id == workspace)
                        .toList())
                .when(ownReviews)
                .workspacesWithExpiredProof(any(), any());
        var erasure = beans.getBean(FeedbackErasure.class);
        var ownErasure = mock(FeedbackErasure.class, delegatesTo(erasure));
        doAnswer(call -> erasure.workspacesWithExpired(call.getArgument(0)).stream()
                        .filter(id -> id == workspace)
                        .toList())
                .when(ownErasure)
                .workspacesWithExpired(any());
        new ResultRetentionService(
                        ownReviews,
                        beans.getBean(ResultRepository.class),
                        ownErasure,
                        beans.getBean(ScanReportService.class),
                        beans.getBean(ScanReportRepository.class),
                        beans.getBean(FeedbackRetentionProperties.class),
                        beans.getBean(PracticeTrialProperties.class),
                        beans.getBean(PlatformTransactionManager.class),
                        beans.getBean(Clock.class))
                .purge();
    }

    @Test
    void shouldClearTheReportOfATrialThatEndedBeforeItsRetention() {
        var expired = endedTrial(Instant.now().minus(Duration.ofDays(31)));
        var recent = endedTrial(Instant.now().minus(Duration.ofDays(1)));

        purge();

        assertThat(getTrial(expired).outcomeRemoved()).isTrue();
        assertThat(jdbc.queryForObject("SELECT report IS NULL FROM review WHERE id=?", Boolean.class, expired))
                .isTrue();
        assertThat(getTrial(recent).outcomeRemoved()).isFalse();
        assertThat(jdbc.queryForObject("SELECT report IS NULL FROM review WHERE id=?", Boolean.class, recent))
                .isFalse();
    }

    @Test
    void shouldKeepTheAnswerAfterTheReportExpiredAndShowTheTrialToItsRequesterOnly() {
        long workspace = scenario.workspace().getId();
        long version = currentVersion();
        var trial = trialEnded("COMPLETE", "DONE", Instant.now().minus(Duration.ofDays(40)));

        purge();

        assertThat(jdbc.queryForObject("SELECT report IS NULL FROM review WHERE id=?", Boolean.class, trial))
                .isTrue();
        assertThat(tried(version)).isEqualTo(new Tried(PracticeTrialState.ANSWERED, trial));
        assertThat(history.tried(workspace, Set.of(version), requester() + 1))
                .containsExactly(Map.entry(version, new Tried(PracticeTrialState.ANSWERED, null)));
        long other = data.inAnotherWorkspace(scenario).workspace().getId();
        assertThat(history.tried(other, Set.of(version), requester())).isEmpty();
    }

    /** The two parts of the rule that only the database can show: which rows are trials, and which digests are equal. */
    @Test
    void shouldKeepTheAnswerWhenAChangeLeavesTheQuestionTheSame() {
        var trial = trialEnded("COMPLETE", "DONE", Instant.now());

        for (var same : List.of(
                versionWith("{guidance,whatGoodLooksLike}", "\"The description names the purpose.\""),
                versionWith("{lineNotes}", "false"),
                versionWith("{reviewOn,events}", "[\"scm.pull_request.merged\"]"),
                // The earlier accepted pins of the same sources.
                versionWith("{reads,contract}", "\"3.0.0\""),
                versionWith("{reads,contract}", "\"3.1.0\"")))
            assertThat(tried(same)).isEqualTo(new Tried(PracticeTrialState.ANSWERED, trial));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("changesOfTheQuestion")
    void shouldSayNotTriedWhenAChangeTouchesTheQuestion(String path, String value) {
        trialEnded("COMPLETE", "DONE", Instant.now());

        assertThat(tried(versionWith(path, value))).isEqualTo(new Tried(PracticeTrialState.NOT_TRIED, null));
    }

    static Stream<Arguments> changesOfTheQuestion() {
        var reads = "{\"contract\":\"3.2.0\",\"sources\":[{\"source\":\"scm.repository.tree\",\"need\":\"REQUIRED\"}]}";
        return Stream.of(
                Arguments.of("{name}", "\"Describe the risk\""),
                Arguments.of("{guidance,whyItMatters}", "\"Reviewers see the risk.\""),
                Arguments.of("{appliesWhen}", "{\"anyOf\":[{\"merged\":true}],\"otherwise\":\"Not merged yet.\"}"),
                Arguments.of("{about}", "\"REVIEWER\""),
                Arguments.of("{reads,sources,0,need}", "\"OPTIONAL\""),
                Arguments.of("{reviewedBy,limits}", "[{\"code\":\"no-runtime\",\"description\":\"Nothing is run.\"}]"),
                Arguments.of("{criteria}", "\"Name the risk.\""),
                Arguments.of("{script}", "\"export default {}\""),
                Arguments.of(
                        "{scan}",
                        "{\"itemKind\":\"scm.file\",\"include\":[\"src/**\"],\"exclude\":[],\"context\":[],\"reads\":"
                                + reads + "}"),
                Arguments.of("{questions}", "[{\"key\":\"names-risk\",\"text\":\"Does it name the risk?\"}]"));
    }

    @ParameterizedTest(name = "{0} trial, practice {1}")
    @CsvSource({"PARTIAL,DONE", "PARTIAL,WITHHELD", "CANCELLED,WITHHELD", "FAILED,FAILED"})
    void shouldSayNoAnswerForATrialThatWasRefusedStoppedOrFailed(String status, String practiceStatus) {
        var trial = trialEnded(status, practiceStatus, Instant.now());

        assertThat(tried(currentVersion())).isEqualTo(new Tried(PracticeTrialState.NO_ANSWER, trial));
    }

    @Test
    void shouldShowARunningTrialAndCountNoRequestedReview() {
        var requested =
                admissions.pending(scenario, Instant.now(), null).review().getId();
        jdbc.update("UPDATE review SET status='COMPLETE',completed_at=now() WHERE id=?", requested);
        jdbc.update("UPDATE review_practice SET status='DONE' WHERE review_id=?", requested);
        assertThat(tried(currentVersion())).isEqualTo(new Tried(PracticeTrialState.NOT_TRIED, null));

        var running = admissions
                .pending(scenario, Instant.now(), null, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL)
                .review()
                .getId();
        assertThat(tried(currentVersion())).isEqualTo(new Tried(PracticeTrialState.RUNNING, running));
    }

    private Tried tried(long version) {
        return Objects.requireNonNull(history.tried(scenario.workspace().getId(), Set.of(version), requester())
                .get(version));
    }

    private long requester() {
        return Objects.requireNonNull(scenario.account().getId());
    }

    private long currentVersion() {
        return Objects.requireNonNull(scenario.practice().getCurrentVersion().getId());
    }

    /** A version saved beside the current one that differs from it in one field. */
    private long versionWith(String path, String value) {
        return Objects.requireNonNull(jdbc.queryForObject(
                """
                INSERT INTO practice_version(workspace_id,practice_id,number,definition,tried)
                SELECT workspace_id,practice_id,(SELECT max(number)+1 FROM practice_version n WHERE n.practice_id=v.practice_id),
                    jsonb_set(definition,CAST(? AS text[]),CAST(? AS jsonb)),true
                FROM practice_version v WHERE workspace_id=? AND id=? RETURNING id
                """, Long.class, path, value, scenario.workspace().getId(), currentVersion()));
    }

    private UUID trialEnded(String status, String practiceStatus, Instant at) {
        var trial = endedTrial(status, at, pending -> "{\"schemaVersion\":1,\"candidates\":[]}");
        jdbc.update(
                "UPDATE review_practice SET status=?,reason=? WHERE review_id=?",
                practiceStatus,
                practiceStatus.equals("DONE") ? null : ReviewStopReason.EXECUTION_INCOMPLETE.name(),
                trial);
        return trial;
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
        return endedTrial("COMPLETE", endedAt, report);
    }

    private UUID endedTrial(String status, Instant endedAt, Function<ReviewAdmissionData.Pending, String> report) {
        var trial = admissions.pending(
                scenario, Instant.now(), null, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL);
        UUID id = trial.review().getId();
        jdbc.update("UPDATE review_item SET state='TRIED' WHERE review_id=?", id);
        jdbc.update(
                "UPDATE review SET status=?,stop_reason=?,completed_at=?,report=CAST(? AS jsonb) WHERE id=?",
                status,
                status.equals("COMPLETE") ? null : ReviewStopReason.EXECUTION_INCOMPLETE.name(),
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
    void shouldReadTheOrderedTrialRowsOnlyInTheirWorkspace(@Autowired TrialReviews reads) {
        long workspace = scenario.workspace().getId();
        long other = data.inAnotherWorkspace(scenario).workspace().getId();
        var pending = admissions.pending(
                scenario,
                Instant.now(),
                scenario.account().getId(),
                "item-version-" + UUID.randomUUID(),
                ReviewOrigin.TRIAL);
        admissions.withheld(pending, ReviewStopReason.NOT_RUN.name());
        var id = pending.review().getId();

        assertThat(reads.find(workspace, id).orElseThrow().requestedById())
                .isEqualTo(scenario.account().getId());
        var practices = reads.practices(workspace, id);
        assertThat(practices)
                .extracting(TrialReviews.TrialPractice::practiceId)
                .hasSize(2)
                .isSorted();
        assertThat(practices.getFirst().practiceId())
                .isEqualTo(scenario.practice().getId());
        assertThat(reads.items(workspace, id))
                .extracting(TrialReviews.TrialItem::state)
                .containsExactly(ReviewItemState.LISTED, ReviewItemState.WITHHELD);

        assertThat(reads.find(other, id)).isEmpty();
        assertThat(reads.practices(other, id)).isEmpty();
        assertThat(reads.items(other, id)).isEmpty();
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
     * ADR 0110, update of 2026-12-23: the admin who started a trial reads its full result through an MCP client, whoever
     * the work is about and whatever that person chose.
     */
    @Test
    void shouldLetAnMcpClientReadTheFullResultOnlyOfTheAdminsOwnTrial() {
        long admin = Objects.requireNonNull(scenario.account().getId());
        long person =
                Objects.requireNonNull(data.member(scenario.workspace().getId()).getId());
        long workspaceId = scenario.workspace().getId();
        UUID own = pendingTrial(admin);
        UUID ofAnother = pendingTrial(person);
        UUID unattributed = pendingTrial(null);

        for (var choice : AiChoice.values()) {
            choose(admin, choice);
            choose(person, choice);
            for (var trial : List.of(own, ofAnother, unattributed)) {
                assertThat(trials.mayReadDetail(workspaceId, trial, admin))
                        .as(choice.name())
                        .isTrue();
                // Neither another admin nor the person started this trial.
                assertThat(trials.mayReadDetail(workspaceId, trial, person)).isFalse();
            }
        }
        // A review of another origin is no trial.
        var request = admissions.pending(scenario, Instant.now(), admin);
        assertThat(trials.mayReadDetail(workspaceId, request.review().getId(), admin))
                .isFalse();
        // The report stays after its source no longer shows the work.
        jdbc.update("UPDATE item SET removed_at = now() WHERE workspace_id = ?", workspaceId);
        assertThat(trials.mayReadDetail(workspaceId, ofAnother, admin)).isTrue();
        assertThat(trials.mayReadDetail(workspaceId, ofAnother, person)).isFalse();
    }

    private UUID pendingTrial(@Nullable Long developer) {
        return admissions
                .pending(scenario, Instant.now(), developer, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL)
                .review()
                .getId();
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
