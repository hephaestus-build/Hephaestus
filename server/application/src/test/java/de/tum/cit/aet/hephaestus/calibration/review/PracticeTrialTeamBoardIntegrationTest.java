package de.tum.cit.aet.hephaestus.calibration.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.calibration.mcp.McpTrialFixtures;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialCitationDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialDTO;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.web.MentoringCopy;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeTrialState;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeTrials;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTermination;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.admission.QuestionAnswer;
import de.tum.cit.aet.hephaestus.reviews.review.report.TrialReport;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.spi.StoppedPractices;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.AdmittedReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.CaptureRoute;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Draft;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Sender;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Submitted;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamAiPermission;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * An admin tries a draft practice on a team's board (ADR 0118, amendment of 2026-12-09): the trial reads one submitted
 * version as a team review does, only its requester reads the detail while a member and the team AI rule permits it, and it records nothing.
 */
class PracticeTrialTeamBoardIntegrationTest extends BaseIntegrationTest {
    private static final ItemKind BOARD = new ItemKind("team.board");
    private static final String QUOTE = "Return the cup at counter 0";
    private static final String REFUSAL = "malformed_candidate";

    /** The summary of the yes to the board's first question, which a run that stopped at its second must not show. */
    private static final String ANSWERED = "The board names the counter where a cup goes back";

    private static final List<QuestionAnswer> STOPPED_AT_SECOND = List.of(
            new QuestionAnswer(
                    "names-counter",
                    QuestionAnswer.Answer.YES,
                    ANSWERED,
                    null,
                    List.of(new QuestionAnswer.Location("board.json", null, 1, 1)),
                    false,
                    null),
            new QuestionAnswer("names-fallback", null, null, null, List.of(), true, QuestionAnswer.Check.EVIDENCE));

    private static final List<QuestionAnswer> DECIDED_AT_SECOND = List.of(
            STOPPED_AT_SECOND.getFirst(),
            new QuestionAnswer(
                    "names-fallback",
                    QuestionAnswer.Answer.NO,
                    "The board has no step for a cup that is not returned",
                    "Add the step that follows when a cup is not returned.",
                    List.of(new QuestionAnswer.Location("board.json", null, 1, 1)),
                    false,
                    null));

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private WorkspaceModelAssignmentRepository bindings;

    @Autowired
    private LlmModelResolver resolver;

    @Autowired
    private JsonMapper mapper;

    @Autowired
    private WebTestClient http;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TeamSubmissions submissions;

    @Autowired
    private ItemIndexService itemIndex;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private PracticeTrialService trials;

    @Autowired
    private PracticeTrials practiceTrials;

    @Autowired
    private StoppedPractices stoppedPractices;

    @Autowired
    private ReviewMemberAiPolicy aiPolicy;

    @Autowired
    private TeamReviewQueryService teamReviews;

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private PlatformTransactionManager transactionManager;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private Scenario course;
    private UUID team;
    private long student;
    private int documents;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        course = data.scenario(BOARD, DefinitionTestFixtures.teamBoard());
        // The dogfood loop tries a practice that reviews nothing yet.
        jdbc.update(
                "UPDATE practice SET state = 'DRAFT' WHERE id = ?",
                course.practice().getId());
        // A review plans only with a model bound to practice reviews; no run calls it.
        AdmittedReviewJobFixtures.snapshot(course.workspace(), connections, models, bindings, resolver, mapper);
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", workspace());
        team = team();
        student = member(team);
        join(team, requester());
    }

    @Test
    void shouldReplayTheSameTrialWhileRunningAndAfterThePracticeChanges() {
        var version = submit(student, team, null);
        var body = trialOf(board(version), null);
        var key = UUID.randomUUID();
        var first = started(body, key);
        assertThat(started(body, key)).isEqualTo(read(first.id()));
        completed(first);
        versions.append(
                course.practice(),
                DefinitionTestFixtures.withCriteria(DefinitionTestFixtures.teamBoard(), "Show each step."),
                requester());
        var replay = started(body, key);
        assertThat(replay).isEqualTo(read(first.id()));
        assertThat(replay.currentVersion()).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review WHERE workspace_id = ?", Long.class, workspace()))
                .isOne();
        assertThat(started(body).id()).isNotEqualTo(first.id());
    }

    @Test
    void shouldReplayOnlyWhatRemainsReadableAfterWithdrawal() {
        var version = submit(student, team, null);
        var body = trialOf(board(version), version.versionId());
        var key = UUID.randomUUID();
        var id = completed(started(body, key));
        submit(student, team, version.itemId());
        withdraw(version);
        var replay = started(body, key);
        assertThat(replay).isEqualTo(read(id));
        assertThat(replay.outcome()).isNull();
    }

    @Test
    void shouldBindTheKeyToItsRequestAndRequester() {
        var version = submit(student, team, null);
        var body = trialOf(board(version), null);
        var key = UUID.randomUUID();
        var trial = started(body, key);
        String token = ReviewIntegrationData.memberToken(course);
        for (var change : Map.of(
                        "itemId",
                        "999999999",
                        "practiceSlug",
                        "another",
                        "versionId",
                        version.versionId().toString(),
                        "practiceVersionId",
                        trial.practiceVersionId())
                .entrySet()) {
            var changed = new HashMap<>(body);
            changed.put(change.getKey(), change.getValue());
            conflict(start(changed, key, token), trial.id());
        }
        conflict(start(body, key, "mock-jwt-member-" + admin()), trial.id());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review WHERE workspace_id = ?", Long.class, workspace()))
                .isOne();
    }

    private static void conflict(WebTestClient.ResponseSpec response, UUID id) {
        response.expectStatus()
                .isEqualTo(422)
                .expectBody(String.class)
                .value(body -> assertThat(body)
                        .contains("trial.refused.request-conflict", "Use a new key for a different trial.")
                        .doesNotContain(id.toString()));
    }

    @Test
    void shouldTryTheNewestVersionOfTheBoardForTheTeamAndRecordNothing() {
        var first = submit(student, team, null);
        var newest = submit(student, team, first.itemId());

        var trial = started(trialOf(board(first), null));

        assertThat(trial.itemVersion()).isEqualTo(newest.versionId().toString());
        assertThat(jdbc.queryForMap(
                        "SELECT kind, origin, audience, audience_team_id, version_kind, item_version, requested_by_id"
                                + " FROM review WHERE id = ?",
                        trial.id()))
                .containsEntry("kind", "TRIAL")
                .containsEntry("origin", "TRIAL")
                .containsEntry("audience", "TEAM")
                .containsEntry("audience_team_id", team)
                .containsEntry("version_kind", "SUBMITTED_VERSION")
                .containsEntry("item_version", newest.versionId().toString())
                .containsEntry("requested_by_id", course.account().getId());
        assertThat(jdbc.queryForObject(
                        "SELECT (SELECT count(*) FROM result WHERE review_id = ?)"
                                + " + (SELECT count(*) FROM feedback WHERE review_id = ?)",
                        Long.class,
                        trial.id(),
                        trial.id()))
                .isZero();
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM review_feedback WHERE review_id = ?", Long.class, trial.id()))
                .isZero();
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_event WHERE review_id = ?", Long.class, trial.id()))
                .isZero();
    }

    /** A trial is an admin's experiment: it is no review on the team's own pages, though its audience is the team. */
    @Test
    void shouldShowATrialOfTheBoardOnNoneOfTheTeamsReviewRoutes() {
        var version = submit(student, team, null);

        UUID trial = started(trialOf(board(version), null)).id();

        assertThat(teamReviews.history(workspace(), team, student, null, 20).content())
                .isEmpty();
        assertThat(teamReviews.findReadable(workspace(), trial, student)).isEmpty();
        assertThat(teamReviews.newestOfEachVersion(workspace(), team, student)).isEmpty();
        // The admin who started it reads it as a trial.
        assertThat(trials.get(
                                workspace(),
                                trial,
                                Objects.requireNonNull(course.account().getId()))
                        .id())
                .isEqualTo(trial);
    }

    @Test
    void shouldRefuseANamedVersionThatWasWithdrawnAsATeamReviewRequestDoes() {
        var first = submit(student, team, null);
        submit(student, team, first.itemId());
        withdraw(first);

        start(trialOf(board(first), first.versionId()))
                .expectStatus()
                .isEqualTo(422)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.REVIEW_REFUSED.uri().toString())
                .jsonPath("$.label.code")
                .isEqualTo("review.refused.version-ended")
                .jsonPath("$.detail")
                .isEqualTo("This version was withdrawn or has expired, so it cannot be reviewed.");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review WHERE workspace_id = ?", Long.class, workspace()))
                .isZero();
    }

    @Test
    void shouldTryTheNewestVersionThatCanStillBeReadWhenTheNewestWasWithdrawn() {
        var older = submit(student, team, null);
        var newest = submit(student, team, older.itemId());
        withdraw(newest);

        var trial = started(trialOf(board(older), null));

        assertThat(trial.itemVersion()).isEqualTo(older.versionId().toString());
    }

    /**
     * Nothing derived from a version outlives it (ADR 0165): once the version that a trial read ends, the trial shows
     * nothing it found, to the web app and to the MCP tool, which reads the same projection. A trial of a version
     * that can still be read keeps what it found.
     */
    @Test
    void shouldShowNothingThatATrialFoundOnceItsVersionIsWithdrawn() {
        var first = submit(student, team, null);
        var newest = submit(student, team, first.itemId());
        UUID ofFirst = completed(started(trialOf(board(first), first.versionId())));
        UUID ofNewest = completed(started(trialOf(board(newest), null)));

        withdraw(first);

        var hidden = read(ofFirst);
        assertThat(hidden.outcome()).isNull();
        assertThat(hidden.outcomeRemoved()).isTrue();
        assertThat(trials.get(
                                workspace(),
                                ofFirst,
                                Objects.requireNonNull(course.account().getId()))
                        .outcome())
                .isNull();
        var kept = read(ofNewest);
        assertThat(kept.outcomeRemoved()).isFalse();
        assertThat(Objects.requireNonNull(kept.outcome()).citations())
                .extracting(TrialCitationDTO::quote)
                .containsExactly(QUOTE);
    }

    @Test
    void shouldShowWhatATrialFoundOnlyToTheAdminWhoStartedIt() {
        var version = submit(student, team, null);
        UUID trial = completed(started(trialOf(board(version), null)));
        var outcome = Objects.requireNonNull(read(trial).outcome());
        assertThat(outcome.outcome()).isEqualTo(ResultOutcome.NOT_MET);
        assertThat(outcome.notRead())
                .as("what the capture left out of the source that the outcome cites")
                .isEqualTo("Hidden layers and images were not read.");
        assertThat(outcome.citations()).extracting(TrialCitationDTO::quote).containsExactly(QUOTE);

        String otherAdmin = "mock-jwt-member-" + admin();
        var unknown = Objects.requireNonNull(readTrial(UUID.randomUUID(), otherAdmin)
                .expectStatus()
                .isNotFound()
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody());
        readTrial(trial, otherAdmin)
                .expectStatus()
                .isNotFound()
                .expectBody(ProblemDetail.class)
                // Spring sets the instance to the request path, which contains the queried id; each request has its id.
                .value(body -> assertThat(body)
                        .usingRecursiveComparison()
                        .ignoringFields("instance", "properties.requestId")
                        .isEqualTo(unknown));
    }

    @Test
    void shouldListATrialOnlyForTheAdminWhoStartedIt() {
        var version = submit(student, team, null);
        UUID trial = completed(started(trialOf(board(version), null)));
        String reviews = "/workspaces/" + course.workspace().getWorkspaceSlug() + "/practices/reviews";
        String otherAdmin = "mock-jwt-member-" + admin();

        http.get()
                .uri(reviews + "?reviewId=" + trial)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(course)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].id")
                .isEqualTo(trial.toString());
        http.get()
                .uri(reviews + "?reviewId=" + trial)
                .headers(h -> h.setBearerAuth(otherAdmin))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content")
                .isEmpty()
                .jsonPath("$.totalElements")
                .isEqualTo(0);
        http.get()
                .uri(reviews + "/tab-counts?reviewId=" + trial)
                .headers(h -> h.setBearerAuth(otherAdmin))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.reviews")
                .isEqualTo(0);
        http.get()
                .uri(reviews + "/" + trial)
                .headers(h -> h.setBearerAuth(otherAdmin))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        http.post()
                .uri(reviews + "/" + trial + "/cancel")
                .headers(h -> h.setBearerAuth(otherAdmin))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldTryTheSubmittedVersionThatTheAdminNames() {
        var first = submit(student, team, null);
        submit(student, team, first.itemId());

        var trial = started(trialOf(board(first), first.versionId()));

        assertThat(trial.itemVersion()).isEqualTo(first.versionId().toString());
        assertThat(jdbc.queryForObject("SELECT item_version FROM review WHERE id = ?", String.class, trial.id()))
                .isEqualTo(first.versionId().toString());
    }

    @Test
    void shouldAnswerANonMemberAsForAnUnknownVersionBeforeReadingTheBoard() {
        var ours = submit(student, team, null);
        var other = team();
        var theirs = submit(member(other), other, null);
        var unknown = notFound(trialOf(board(ours), UUID.randomUUID()));

        assertThat(notFound(trialOf(board(theirs), theirs.versionId()))).isEqualTo(unknown);
        assertThat(notFound(trialOf(board(theirs), null))).isEqualTo(unknown);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review WHERE workspace_id = ?", Long.class, workspace()))
                .isZero();
    }

    private byte[] notFound(Map<String, String> request) {
        var body = Objects.requireNonNull(start(request)
                .expectStatus()
                .isNotFound()
                .expectBody(ObjectNode.class)
                .returnResult()
                .getResponseBody());
        assertThat(body.path("detail").asString()).contains("submitted version");
        body.remove("requestId");
        return mapper.writeValueAsBytes(body);
    }

    @Test
    void shouldWithholdTheOutcomeWhenTheRequesterLeavesWhileTheTrialRuns() {
        var running = started(trialOf(board(submit(student, team, null)), null));
        leave();
        assertWithheld(completed(running));
    }

    @Test
    void shouldCheckMembershipAgainEvenBetweenTheReadAndTheMcpResponse() {
        UUID id = completed(started(trialOf(board(submit(student, team, null)), null)));
        var loaded = trials.get(workspace(), id, requester());
        var visible = web(id);
        assertThat(visible.has("audience")).isFalse();
        assertThat(visible.toString()).contains(QUOTE, "board.json", "NOT_MET");
        assertThat(mcp(loaded).toString()).contains(QUOTE, "board.json", "NOT_MET");

        leave();

        assertMcpWithheld(mcp(loaded));
        assertWithheld(id);
        join(team, requester());
        assertThat(web(id).toString()).contains(QUOTE);
        assertThat(mcp(trials.get(workspace(), id, requester())).toString()).contains(QUOTE);
    }

    @Test
    void shouldWithholdTheSameFieldsWhenTheCourseStopsPermittingTeamWork() {
        UUID id = completed(started(trialOf(board(submit(student, team, null)), null)));
        var loaded = trials.get(workspace(), id, requester());
        jdbc.update("UPDATE workspace SET team_mentor_enabled = false WHERE id = ?", workspace());

        assertMcpWithheld(mcp(loaded));
        assertWithheld(id);
    }

    /** A refusal code of team work hints at the outcome, so it leaves with the outcome. */
    @Test
    void shouldWithholdTheRefusalOfATeamTrialFromAnAdminOutsideTheTeam() {
        var loaded = trials.get(workspace(), refused(), requester());
        assertThat(loaded.outcome()).isNull();
        assertThat(loaded.withheldReason()).isEqualTo(REFUSAL);

        leave();

        var body = mcp(loaded);
        assertMcpWithheld(body);
        assertThat(body.toString()).doesNotContainIgnoringCase(REFUSAL);
    }

    /** The web read and the MCP read agree: a member sees the reason, someone outside the team sees neither it nor why. */
    @Test
    void shouldWithholdTheRefusalOfATeamTrialFromTheWebReadOnceTheRequesterLeaves() {
        UUID id = refused();
        assertThat(web(id).path("withheldReason").asString()).isEqualTo(REFUSAL);

        leave();

        var body = web(id);
        assertWithheldBody(body);
        assertThat(body.toString()).doesNotContainIgnoringCase(REFUSAL);
    }

    /** The state is about the practice: whether any trial of its question gave an answer. It does not open a trial. */
    @Test
    void shouldGiveAnAdminWhoLeftTheTeamTheTrialStateOfThePracticeAndWithholdEachTrial() {
        UUID refused = refused();
        leave();

        assertThat(practiceTrialState()).isEqualTo(PracticeTrialState.NO_ANSWER);
        assertMcpWithheld(mcp(trials.get(workspace(), refused, requester())));

        join(team, requester());
        UUID answered = completed(started(trialOf(board(submit(student, team, null)), null)));
        leave();

        assertThat(practiceTrialState()).isEqualTo(PracticeTrialState.ANSWERED);
        assertWithheld(answered);
        assertMcpWithheld(mcp(trials.get(workspace(), refused, requester())));
    }

    private PracticeTrialState practiceTrialState() {
        long version =
                Objects.requireNonNull(course.practice().getCurrentVersion().getId());
        return Objects.requireNonNull(practiceTrials
                        .tried(workspace(), Set.of(version), requester())
                        .get(version))
                .state();
    }

    @Test
    void shouldWithholdTheRefusalOfATeamTrialFromTheWebReadWhileTheTeamMentorIsOff() {
        UUID id = refused();
        jdbc.update("UPDATE workspace SET team_mentor_enabled = false WHERE id = ?", workspace());

        var body = web(id);
        assertWithheldBody(body);
        assertThat(body.toString()).doesNotContainIgnoringCase(REFUSAL);
    }

    /**
     * Someone outside the team cannot tell a trial that found an outcome, and lost it, from a trial that was refused:
     * the removal flag would show it.
     */
    @Test
    void shouldAnswerAnAdminOutsideTheTeamTheSameForARefusedTrialAndForOneWhoseOutcomeWasRemoved() {
        var first = submit(student, team, null);
        var newest = submit(student, team, first.itemId());
        UUID refused = refused();
        UUID cleared = completed(started(trialOf(board(submit(student, team, null)), null)));
        UUID ended = completed(started(trialOf(board(first), first.versionId())));
        UUID kept = completed(started(trialOf(board(newest), null)));
        jdbc.update("UPDATE review SET report = NULL WHERE id = ?", cleared);
        withdraw(first);
        assertThat(web(cleared).path("outcomeRemoved").asBoolean()).isTrue();
        assertThat(web(ended).path("outcomeRemoved").asBoolean()).isTrue();
        assertThat(web(refused).path("status").asString()).isEqualTo("PARTIAL");
        assertThat(web(refused).path("stopReason").asString()).isEqualTo(ReviewStopReason.EXECUTION_INCOMPLETE.name());

        leave();

        // Admission ends a refused trial as PARTIAL; the trial that found an outcome ends as COMPLETE.
        assertThat(web(cleared).path("status").asString()).isEqualTo("COMPLETE");
        var expected = withoutIdentity(web(refused));
        assertWithheldBody(expected);
        for (UUID id : List.of(cleared, ended, kept)) {
            assertThat(withoutIdentity(web(id))).isEqualTo(expected);
        }
        var expectedMcp = withoutIdentity(mcp(trials.get(workspace(), refused, requester())));
        assertMcpWithheld(expectedMcp);
        for (UUID id : List.of(cleared, ended, kept)) {
            assertThat(withoutIdentity(mcp(trials.get(workspace(), id, requester()))))
                    .isEqualTo(expectedMcp);
        }
    }

    /**
     * A run that measured nothing says why, whoever reads it: a capture failure is no claim about the work, and the
     * team rule withholds only what an admission refusal or an outcome would show.
     */
    @Test
    void shouldKeepWhyARunMeasuredNothingForAnAdminOutsideTheTeam() {
        // ReviewJobCompletionService closes a review that the readiness check refused as PARTIAL with this reason.
        UUID notReady = unmeasured(ReviewStatus.PARTIAL, ReviewStopReason.READINESS_REFUSED);
        // A run that failed after it started: its job closes the review as PARTIAL with the stop of the run.
        UUID failed = unmeasured(ReviewStatus.PARTIAL, ReviewStopReason.EXECUTION_FAILED);
        var notReadyBefore = web(notReady);
        var failedBefore = web(failed);
        var notReadyMcpBefore = mcp(trials.get(workspace(), notReady, requester()));
        var failedMcpBefore = mcp(trials.get(workspace(), failed, requester()));
        assertThat(notReadyBefore.path("status").asString()).isEqualTo("PARTIAL");
        assertThat(notReadyBefore.path("stopReason").asString()).isEqualTo("READINESS_REFUSED");
        assertThat(notReadyBefore.path("withheldReason").asString()).isEqualTo("READINESS_REFUSED");
        assertThat(failedBefore.path("stopReason").asString()).isEqualTo("EXECUTION_FAILED");

        leave();

        assertThat(web(notReady)).isEqualTo(notReadyBefore);
        assertThat(web(failed)).isEqualTo(failedBefore);
        assertThat(mcp(trials.get(workspace(), notReady, requester()))).isEqualTo(notReadyMcpBefore);
        assertThat(mcp(trials.get(workspace(), failed, requester()))).isEqualTo(failedMcpBefore);
        assertThat(notReadyMcpBefore.path("status").asString()).isEqualTo("PARTIAL");
        assertThat(notReadyMcpBefore.path("withheldReason").asString()).isEqualTo("READINESS_REFUSED");
        assertThat(failedMcpBefore.path("stopReason").asString()).isEqualTo("EXECUTION_FAILED");
    }

    /** A trial of the board that ended without a result, as the stop of its run leaves it. */
    private UUID unmeasured(ReviewStatus status, ReviewStopReason stop) {
        var running = started(trialOf(board(submit(student, team, null)), null));
        jdbc.update(
                "UPDATE review_item SET state = 'WITHHELD', reason = ? WHERE review_id = ?",
                ReviewWithholdings.unmeasured(stop).name(),
                running.id());
        jdbc.update(
                "UPDATE review SET status = ?, stop_reason = ?, completed_at = now() WHERE id = ?",
                status.name(),
                stop.name(),
                running.id());
        return running.id();
    }

    /** A trial that has not ended, or that was cancelled, was not completed, so it never reads as complete. */
    @Test
    void shouldKeepTheStatusOfATrialThatDidNotEndWhileWithholdingWhatItFoundFromAnAdminOutsideTheTeam() {
        // A workspace runs a limited number of trials at once, so the cancelled trial ends before the open one starts.
        var cancelled =
                started(trialOf(board(submit(student, team, null)), null)).id();
        jdbc.update("UPDATE review_item SET state = 'WITHHELD', reason = ? WHERE review_id = ?", REFUSAL, cancelled);
        jdbc.update(
                "UPDATE review SET status = 'CANCELLED', stop_reason = 'CANCELLED', completed_at = now() WHERE id = ?",
                cancelled);
        var running = started(trialOf(board(submit(student, team, null)), null)).id();
        jdbc.update("UPDATE review_item SET state = 'WITHHELD', reason = ? WHERE review_id = ?", REFUSAL, running);
        String runningStatus = web(running).path("status").asString();
        assertThat(runningStatus).isNotEqualTo("COMPLETE");
        assertThat(web(running).path("withheldReason").asString()).isEqualTo(REFUSAL);

        leave();

        var openBody = web(running);
        assertThat(openBody.path("status").asString()).isEqualTo(runningStatus);
        assertThat(openBody.hasNonNull("withheldReason")).isFalse();
        assertThat(openBody.path("outcomeRemoved").asBoolean(true)).isFalse();
        var cancelledBody = web(cancelled);
        assertThat(cancelledBody.path("status").asString()).isEqualTo("CANCELLED");
        assertThat(cancelledBody.path("stopReason").asString()).isEqualTo("CANCELLED");
        assertThat(cancelledBody.hasNonNull("withheldReason")).isFalse();
        for (JsonNode body : List.of(openBody, cancelledBody)) {
            assertThat(body.toString()).doesNotContainIgnoringCase(REFUSAL);
        }
        assertThat(mcp(trials.get(workspace(), running, requester()))
                        .path("nextStep")
                        .isNull())
                .isTrue();
    }

    /** What differs between two trials of the same practice, even when they read the same. */
    private static JsonNode withoutIdentity(JsonNode body) {
        var copy = ((ObjectNode) body).deepCopy();
        copy.remove(List.of("id", "createdAt", "completedAt", "itemId", "itemVersion"));
        return copy;
    }

    /**
     * A trial of the board that ended with a candidate refusal and no outcome. Admission withholds the member, and
     * {@code ReviewTermination.complete} closes such a review as PARTIAL with the reason that
     * {@code ReviewTermination.unmeasuredReason} gives, which these columns copy.
     */
    private UUID refused() {
        var running = started(trialOf(board(submit(student, team, null)), null));
        jdbc.update("UPDATE review_item SET state = 'WITHHELD', reason = ? WHERE review_id = ?", REFUSAL, running.id());
        jdbc.update(
                "UPDATE review SET status = 'PARTIAL', stop_reason = ?, completed_at = now() WHERE id = ?",
                ReviewTermination.unmeasuredReason(Set.of(REFUSAL)).name(),
                running.id());
        return running.id();
    }

    private void leave() {
        assertThat(jdbc.update(
                        "DELETE FROM project_team_member WHERE workspace_id = ? AND team_id = ? AND account_id = ?",
                        workspace(),
                        team,
                        requester()))
                .isOne();
    }

    private long requester() {
        return Objects.requireNonNull(course.account().getId());
    }

    private JsonNode web(UUID id) {
        return Objects.requireNonNull(readTrial(id, ReviewIntegrationData.memberToken(course))
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    private JsonNode mcp(TrialDTO loaded) {
        return McpTrialFixtures.response(mapper, trials.forClient(workspace(), loaded, requester()));
    }

    private void assertWithheld(UUID id) {
        assertWithheldBody(web(id));
        assertThat(trials.mayReadDetail(workspace(), id, requester())).isFalse();
        assertMcpWithheld(mcp(trials.get(workspace(), id, requester())));
        assertThat(jdbc.queryForObject("SELECT report IS NOT NULL FROM review WHERE id = ?", Boolean.class, id))
                .isTrue();
    }

    private static void assertMcpWithheld(JsonNode body) {
        assertWithheldBody(body);
        assertThat(body.path("detailWithheld").asBoolean()).isTrue();
        assertThat(body.path("nextStep").asString()).isEqualTo("WITHHELD");
        assertThat(body.path("problems").isNull()).isTrue();
        assertThat(body.path("citations").isNull()).isTrue();
    }

    private static void assertWithheldBody(JsonNode body) {
        assertThat(body.path("status").asString()).isEqualTo("COMPLETE");
        assertThat(body.path("withheldReason").asString()).isEqualTo("RESULT_WITHHELD");
        assertThat(body.path("outcomeRemoved").asBoolean(true)).isFalse();
        assertThat(body.hasNonNull("outcome")).isFalse();
        assertThat(body.toString())
                .doesNotContain(QUOTE, "board.json", "NOT_MET", "The board has no step", "The board quotes");
    }

    /**
     * A run that stopped at a question has no outcome, so it shows its reason and no answer: not to a member of the
     * team, and not to an admin who left it.
     */
    @Test
    void shouldShowNoAnswerOfARunThatStoppedAtAQuestion() {
        UUID id = withheld(
                started(trialOf(board(submit(student, team, null)), null)), "EXECUTION_FAILED", STOPPED_AT_SECOND);
        assertNoAnswer(web(id));
        assertNoAnswer(mcp(trials.get(workspace(), id, requester())));

        leave();

        assertNoAnswer(web(id));
        assertNoAnswer(mcp(trials.get(workspace(), id, requester())));
    }

    /**
     * Admission refused the Not met that the answers decided, because the capture does not hold a source that it names.
     * The no it rests on must not read as a claim about the work.
     */
    @Test
    void shouldShowNoAnswerOfAResultThatAdmissionRefused() {
        UUID id = withheld(
                started(trialOf(board(submit(student, team, null)), null)), "source_unavailable", DECIDED_AT_SECOND);

        var body = web(id);
        assertThat(body.path("withheldReason").asString()).isEqualTo("source_unavailable");
        assertNoAnswer(body);
        assertNoAnswer(mcp(trials.get(workspace(), id, requester())));
    }

    /** The answers go out with the outcome that admission accepted, while the requester may read it, and only then. */
    @Test
    void shouldShowTheAnswersWithAnAcceptedOutcomeWhileTheRequesterMayReadIt() {
        UUID id = completed(started(trialOf(board(submit(student, team, null)), null)), DECIDED_AT_SECOND);

        var body = web(id);
        assertThat(body.path("questions").size()).isEqualTo(2);
        assertThat(body.path("questions").path(0).path("summary").asString()).isEqualTo(ANSWERED);
        assertThat(body.path("questions").path(1).path("answer").asString()).isEqualTo("NO");
        var client = mcp(trials.get(workspace(), id, requester()));
        assertThat(client.path("questions").path(0).path("claim").asString()).isEqualTo(ANSWERED);

        leave();

        assertNoAnswer(web(id));
        assertNoAnswer(mcp(trials.get(workspace(), id, requester())));
    }

    private static void assertNoAnswer(JsonNode body) {
        assertThat(body.path("questions").isArray()).isTrue();
        assertThat(body.path("questions").size()).isZero();
        assertThat(body.toString()).doesNotContain(ANSWERED, "names-counter", "names-fallback");
    }

    /** Ends the trial without an outcome, as a run that stopped or a refusal of admission leaves it. */
    private UUID withheld(TrialDTO trial, String reason, List<QuestionAnswer> answers) {
        var report = new TrialReport(
                TrialReport.VERSION,
                List.of(),
                List.of(new TrialReport.Answers(course.practice().getId(), Long.parseLong(trial.itemId()), answers)));
        jdbc.update("UPDATE review_item SET state = 'WITHHELD', reason = ? WHERE review_id = ?", reason, trial.id());
        jdbc.update(
                "UPDATE review SET status = 'PARTIAL', stop_reason = ?, completed_at = now(), report = CAST(? AS jsonb)"
                        + " WHERE id = ?",
                ReviewTermination.unmeasuredReason(Set.of(reason)).name(),
                mapper.writeValueAsString(report),
                trial.id());
        return trial.id();
    }

    /** A refusal must not show whether another team's version exists: it reads as a version that does not exist. */
    @Test
    void shouldAnswerAVersionOfAnotherTeamsBoardAsAnUnknownVersion() {
        var ours = submit(student, team, null);
        var otherTeam = team();
        var theirs = submit(member(otherTeam), otherTeam, null);

        start(trialOf(board(ours), theirs.versionId()))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        start(trialOf(board(ours), UUID.randomUUID()))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review WHERE workspace_id = ?", Long.class, workspace()))
                .isZero();
    }

    /**
     * The team AI rule decides a trial of a board as it decides a team review: with it off, no trial starts, the claim
     * cancels a trial that started before with {@code TEAM_AI_NOT_PERMITTED} before any model call, and the admin's MCP
     * client gets no detail.
     */
    @Test
    void shouldKeepTheBoardFromEveryModelAndTheDetailFromTheClientWhileTheTeamAiRuleIsOff() {
        var version = submit(student, team, null);
        long admin = requester();
        UUID trial = started(trialOf(board(version), null)).id();
        jdbc.update("UPDATE workspace SET team_mentor_enabled = false WHERE id = ?", workspace());

        start(trialOf(board(version), null))
                .expectStatus()
                .isEqualTo(422)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.REVIEW_REFUSED.uri().toString())
                .jsonPath("$.label.code")
                .isEqualTo("review.refused.team-ai-not-permitted")
                .jsonPath("$.detail")
                .isEqualTo(TeamAiPermission.NOT_PERMITTED);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review WHERE workspace_id = ?", Long.class, workspace()))
                .isOne();
        assertThat(aiPolicy.refusesTeamWork(workspace(), trial)).isTrue();
        assertThat(trials.mayReadDetail(workspace(), trial, admin)).isFalse();

        // Each member's own choice does not decide the team's shared work; the team rule does.
        jdbc.update("UPDATE account SET ai_choice = 'NO_AI', ai_choice_at = now() WHERE id = ?", student);
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", workspace());
        assertThat(aiPolicy.refusesTeamWork(workspace(), trial)).isFalse();
        assertThat(trials.mayReadDetail(workspace(), trial, admin)).isTrue();
        // Another admin did not start this trial.
        assertThat(trials.mayReadDetail(workspace(), trial, admin())).isFalse();
    }

    /**
     * A practice version or an item of another workspace answers as one that does not exist (ADR 0084), and so does a
     * version of another practice: the answer tells nothing of where it is.
     */
    @Test
    void shouldAnswerAVersionOrAnItemOfAnotherWorkspaceAsOneThatDoesNotExist() {
        long board = board(submit(student, team, null));
        var other = data.scenario();
        var unknownPractice =
                missing(start(Map.of("practiceSlug", "no-such-practice", "itemId", Long.toString(board))));
        for (long version : new long[] {
            Objects.requireNonNull(other.practice().getCurrentVersion().getId()),
            Long.MAX_VALUE,
            versionOfAnotherPractice()
        }) {
            var body = new HashMap<>(trialOf(board, null));
            body.put("practiceVersionId", Long.toString(version));
            assertThat(missing(start(body)))
                    .usingRecursiveComparison()
                    .ignoringFields("properties.requestId")
                    .isEqualTo(unknownPractice);
        }

        var unknownItem = missing(start(trialOf(Long.MAX_VALUE, null)));
        assertThat(missing(start(trialOf(Objects.requireNonNull(other.item().getId()), null))))
                .usingRecursiveComparison()
                .ignoringFields("properties.requestId")
                .isEqualTo(unknownItem);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review WHERE workspace_id = ?", Long.class, workspace()))
                .isZero();
    }

    private long versionOfAnotherPractice() {
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace(),
                "other-" + UUID.randomUUID().toString().substring(0, 8),
                BOARD,
                DefinitionTestFixtures.teamBoard(),
                null,
                0,
                course.account().getId()));
        return Objects.requireNonNull(practice.getCurrentVersion().getId());
    }

    private static ProblemDetail missing(WebTestClient.ResponseSpec response) {
        return Objects.requireNonNull(response.expectStatus()
                .isNotFound()
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody());
    }

    /** A team kind with no reviewable descriptor, and work that is neither GitHub, GitLab nor a team's, are refused. */
    @Test
    void shouldRefuseEveryOtherKindOfWorkAndAVersionOfWorkThatHasNone() {
        for (var kind : new String[] {"team.model", "chat.thread"}) {
            var other = data.onOtherWork(course, new ItemKind(kind), randomSourceId());
            start(trialOf(Objects.requireNonNull(other.item().getId()), null))
                    .expectStatus()
                    .isEqualTo(422)
                    .expectBody()
                    .jsonPath("$.type")
                    .isEqualTo(ProblemType.REVIEW_REFUSED.uri().toString())
                    .jsonPath("$.label.code")
                    .isEqualTo("review.refused.trial-kind-unreadable")
                    .jsonPath("$.detail")
                    .isEqualTo("A trial can read a GitHub or GitLab pull request, merge request or issue, or a team's"
                            + " submitted work.");
        }
        var pullRequest = data.onOtherWork(course, new ItemKind("scm.pull_request"), randomSourceId());
        start(trialOf(Objects.requireNonNull(pullRequest.item().getId()), UUID.randomUUID()))
                .expectStatus()
                .isEqualTo(422)
                .expectBody()
                .jsonPath("$.label.code")
                .isEqualTo("review.refused.version-not-nameable")
                .jsonPath("$.detail")
                .isEqualTo("Only a team's submitted work has versions to name.");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review WHERE workspace_id = ?", Long.class, workspace()))
                .isZero();
    }

    @Test
    void shouldRefuseATrialOfAPracticeOfAnotherKindAndSayWhatItReviews() {
        var first = submit(student, team, null);
        var pullRequests = versions.create(new PracticeVersionService.NewPractice(
                workspace(),
                "name-the-change",
                new ItemKind("scm.pull_request"),
                DefinitionTestFixtures.definition(),
                null,
                0,
                course.account().getId()));
        var body = new HashMap<>(trialOf(board(first), null));
        body.put("practiceSlug", pullRequests.getSlug());

        refused(body, "trial.refused.other-kind");
    }

    /** An admin asks for a trial, so a stop leaves no practice out of it. The stop holds back a requested review. */
    @Test
    void shouldTryAStoppedPracticeWithoutWithholdingIt() {
        var first = submit(student, team, null);
        long practice = course.practice().getId();
        jdbc.update("UPDATE practice SET state = 'STOPPED', stopped_at = now() WHERE id = ?", practice);

        var trial = started(trialOf(board(first), null));

        assertThat(trial.practiceState()).isEqualTo(PracticeState.STOPPED);
        jdbc.update("UPDATE practice SET stopped_at = clock_timestamp() WHERE id = ?", practice);
        assertThat(stoppedPractices.ofReview(workspace(), trial.id())).isEmpty();
    }

    /** A version copied from a practice that nobody reviews cannot be tried until that changes. */
    @Test
    void shouldRefuseATrialOfAVersionThatHephaestusDoesNotReviewAndSaySo() {
        var first = submit(student, team, null);
        redefine("{reviewedBy,by}", "\"NOBODY\"");

        refused(trialOf(board(first), null), "trial.refused.not-reviewed-by-hephaestus");
    }

    @Test
    void shouldRefuseATrialOfAVersionThatAsksForAnEventThatABoardDoesNotOffer() {
        var first = submit(student, team, null);
        redefine("{reviewOn,events}", "[\"scm.pull_request.opened\"]");

        refused(trialOf(board(first), null), "trial.refused.unoffered-capabilities");
    }

    @Test
    void shouldRefuseATrialOfAVersionWhoseReadsHephaestusCannotCaptureForABoard() {
        var first = submit(student, team, null);
        redefine("{reads,sources}", "[{\"source\":\"outline.documents\",\"need\":\"REQUIRED\"}]");

        refused(trialOf(board(first), null), "trial.refused.uncapturable-reads");
    }

    /** The label code names the cause; the detail is its catalog text, with the next step. No review starts. */
    private void refused(Map<String, String> body, String code) {
        start(body)
                .expectStatus()
                .isEqualTo(422)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.TRIAL_REFUSED.uri().toString())
                .jsonPath("$.label.code")
                .isEqualTo(code)
                .jsonPath("$.detail")
                .isEqualTo(MentoringCopy.text(code));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review WHERE workspace_id = ?", Long.class, workspace()))
                .isZero();
    }

    /** Rewrites the current version as a stored version can hold it: authoring refuses each of these definitions. */
    private void redefine(String path, String value) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = replica");
            int rewritten = jdbc.update(
                    "UPDATE practice_version SET definition = jsonb_set(definition, CAST(? AS text[]), CAST(? AS jsonb))"
                            + " WHERE id = ?",
                    path,
                    value,
                    course.practice().getCurrentVersion().getId());
            assertThat(rewritten).isEqualTo(1);
        });
    }

    private Map<String, String> trialOf(long itemId, @Nullable UUID versionId) {
        var body = new HashMap<String, String>();
        body.put("practiceSlug", course.practice().getSlug());
        body.put("itemId", Long.toString(itemId));
        if (versionId != null) body.put("versionId", versionId.toString());
        return body;
    }

    private WebTestClient.ResponseSpec start(Map<String, String> body) {
        return start(body, UUID.randomUUID(), ReviewIntegrationData.memberToken(course));
    }

    private WebTestClient.ResponseSpec start(Map<String, String> body, UUID key, String token) {
        return http.post()
                .uri("/workspaces/" + course.workspace().getWorkspaceSlug() + "/practice-trials")
                .header("Idempotency-Key", key.toString())
                .headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    private TrialDTO read(UUID trial) {
        return Objects.requireNonNull(readTrial(trial, ReviewIntegrationData.memberToken(course))
                .expectStatus()
                .isOk()
                .expectBody(TrialDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec readTrial(UUID trial, String token) {
        return http.get()
                .uri("/workspaces/" + course.workspace().getWorkspaceSlug() + "/practice-trials/" + trial)
                .headers(h -> h.setBearerAuth(token))
                .exchange();
    }

    /** Ends the trial as admission does when it accepts a candidate that quotes the board. */
    private UUID completed(TrialDTO trial) {
        return completed(trial, null);
    }

    private UUID completed(TrialDTO trial, @Nullable List<QuestionAnswer> answers) {
        var citation = new EvidenceCitation(
                new SourceKind("team.board.document"),
                "inputs/sources/team/board.json",
                "board.json",
                null,
                null,
                1,
                1,
                QUOTE,
                null,
                null);
        var candidate = new ResultCandidate(
                course.practice().getId(),
                Long.parseLong(trial.practiceVersionId()),
                Long.parseLong(trial.itemId()),
                Objects.requireNonNull(trial.itemVersion()),
                null,
                ResultOutcome.NOT_MET,
                "The board has no step for a cup that is not returned",
                "The board quotes the counter but no step after it.",
                new ResultEvidence(List.of(citation), null, null, List.of()),
                null,
                new HostCoverage(true, null, 1, 0, 0, List.of()),
                List.of());
        jdbc.update("UPDATE review_item SET state = 'TRIED' WHERE review_id = ?", trial.id());
        jdbc.update(
                "UPDATE review_practice SET status = 'DONE', capture_decision = CAST(? AS jsonb) WHERE review_id = ?",
                """
                {"leftOut": {"team.board.document": ["HIDDEN", "IMAGE"], "conversation.thread": ["THREAD_NOT_STORED_WHOLE"]}}""",
                trial.id());
        jdbc.update(
                "UPDATE review SET status = 'COMPLETE', completed_at = now(), report = CAST(? AS jsonb) WHERE id = ?",
                mapper.writeValueAsString(new TrialReport(
                        TrialReport.VERSION,
                        List.of(candidate),
                        answers == null
                                ? null
                                : List.of(new TrialReport.Answers(
                                        course.practice().getId(), Long.parseLong(trial.itemId()), answers)))),
                trial.id());
        return trial.id();
    }

    /** Withdraws the version as a member of its team does, which clears its title and content. */
    private void withdraw(Submitted version) {
        http.delete()
                .uri(
                        "/workspaces/{slug}/team-projects/{team}/versions/{version}",
                        course.workspace().getWorkspaceSlug(),
                        team,
                        version.versionId())
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + student))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
    }

    private TrialDTO started(Map<String, String> body) {
        return started(body, UUID.randomUUID());
    }

    private TrialDTO started(Map<String, String> body, UUID key) {
        return Objects.requireNonNull(start(body, key, ReviewIntegrationData.memberToken(course))
                .expectStatus()
                .isAccepted()
                .expectBody(TrialDTO.class)
                .returnResult()
                .getResponseBody());
    }

    /** The item that reviews and trials name for the submitted team item. */
    private long board(Submitted submitted) {
        return itemIndex
                .findSource(workspace(), BOARD.value(), submitted.itemId())
                .orElseThrow()
                .itemId();
    }

    private Submitted submit(long account, UUID teamId, @Nullable Long itemId) {
        // Each version differs, because a submission equal to the newest returns the newest.
        String text = """
                {"normalizer":"figma-selection/1","elements":[\
                {"id":"1:1","kind":"sticky","parent":null,"text":"Return the cup at counter %d"}],"limitations":[]}\
                """.formatted(documents++);
        return submissions.submit(
                new Sender(workspace(), teamId, account),
                CaptureRoute.PLUGIN_CAPTURE,
                new Draft(
                        itemId,
                        BOARD,
                        "figma-selection/1",
                        text.getBytes(StandardCharsets.UTF_8),
                        "Cup return",
                        null,
                        null,
                        null),
                UUID.randomUUID());
    }

    private UUID team() {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                id,
                workspace());
        return id;
    }

    private long member(UUID teamId) {
        long id = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(course.workspace(), id, WorkspaceRole.MEMBER);
        join(teamId, id);
        return id;
    }

    private void join(UUID teamId, long id) {
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                workspace(),
                teamId,
                id);
    }

    private long admin() {
        long id = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Staff", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(course.workspace(), id, WorkspaceRole.ADMIN);
        return id;
    }

    private static long randomSourceId() {
        return ThreadLocalRandom.current().nextLong(1000000000000L, Long.MAX_VALUE);
    }

    private long workspace() {
        return Objects.requireNonNull(course.workspace().getId());
    }
}
