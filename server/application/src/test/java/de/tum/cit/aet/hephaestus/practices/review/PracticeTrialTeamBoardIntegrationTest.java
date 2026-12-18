package de.tum.cit.aet.hephaestus.practices.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agent.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.agent.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.agent.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.core.web.MentoringCopy;
import de.tum.cit.aet.hephaestus.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.CaptureRoute;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.Draft;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.Sender;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.Submitted;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.integration.submission.adapter.TeamItemSource;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.mcp.McpTrialFixtures;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.practices.review.admission.QuestionAnswer;
import de.tum.cit.aet.hephaestus.practices.review.dto.TrialCitationDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.TrialDTO;
import de.tum.cit.aet.hephaestus.practices.review.report.TrialReport;
import de.tum.cit.aet.hephaestus.practices.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.practices.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.practices.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.practices.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.AdmittedReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.spi.TeamAiPermission;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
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
    private ReviewAdmissionData admissions;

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
    private ReviewMemberAiPolicy aiPolicy;

    @Autowired
    private TeamReviewQueryService teamReviews;

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoSpyBean
    private PersonProcessingSuppression suppression;

    @MockitoSpyBean
    private ReviewRepository reviewRows;

    @Autowired
    private ReviewClosure closure;

    // The scenarios' pull requests have no rows behind them; McpWriteToolsIntegrationTest reads trials of monitored
    // work through the real source check.
    @MockitoBean
    private ScmItemSourceAccess source;

    /** Real, except where a test refuses the board's check while its version still reads as available. */
    @MockitoSpyBean
    private TeamItemSource boardSource;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private Scenario course;
    private UUID team;
    private long student;
    private int documents;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        when(source.kinds()).thenReturn(Set.of(new ItemKind("scm.pull_request")));
        when(source.permits(any(), any())).thenReturn(true);
        when(source.permits(any(), any(), any())).thenReturn(true);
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
    void shouldTryTheNewestVersionOfTheBoardForTheTeamAndRecordNothing() {
        var first = submit(student, team, null);
        var newest = submit(student, team, first.itemId());

        var trial = started(trialOf(board(first), null));

        assertThat(trial.itemVersion()).isEqualTo(newest.versionId().toString());
        assertThat(jdbc.queryForMap(
                        "SELECT kind, origin, audience, audience_team_id, version_kind, item_version, requested_by_id"
                                + " FROM review WHERE id = ?",
                        trial.id()))
                .containsEntry("kind", "ITEM")
                .containsEntry("origin", "TRIAL")
                .containsEntry("audience", "TEAM")
                .containsEntry("audience_team_id", team)
                .containsEntry("version_kind", "SUBMITTED_VERSION")
                .containsEntry("item_version", newest.versionId().toString())
                .containsEntry("requested_by_id", course.account().getId());
        assertThat(jdbc.queryForObject(
                        "SELECT (SELECT count(*) FROM result WHERE review_id = ?)"
                                + " + (SELECT count(*) FROM feedback WHERE review_id = ?)"
                                + " + (SELECT count(*) FROM team_feedback WHERE review_id = ?)",
                        Long.class,
                        trial.id(),
                        trial.id(),
                        trial.id()))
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

    /**
     * A restriction on the person who submitted the version withholds what a trial of it found, as it withholds the
     * content of a team review, and the trial shows it again once the restriction lifts. A trial of another team's work
     * keeps what it found. The MCP tool reads the same projection.
     */
    @Test
    void shouldShowNothingThatATrialFoundWhileARestrictionCoversTheSubmitter() {
        long admin = Objects.requireNonNull(course.account().getId());
        UUID otherTeam = team();
        join(otherTeam, admin);
        var control = submit(member(otherTeam), otherTeam, null);
        UUID ofControl = completed(started(trialOf(board(control), null)));
        var version = submit(student, team, null);
        UUID trial = completed(started(trialOf(board(version), null)));

        UUID restriction = restrict(student);

        var withheld = read(trial);
        assertThat(withheld.outcome()).isNull();
        assertThat(withheld.outcomeRemoved()).isTrue();
        assertThat(trials.get(workspace(), trial, admin).outcome()).isNull();
        assertThat(Objects.requireNonNull(read(ofControl).outcome()).citations())
                .extracting(TrialCitationDTO::quote)
                .containsExactly(QUOTE);

        jdbc.update("DELETE FROM identity_restriction WHERE id = ?", restriction);

        var shown = read(trial);
        assertThat(shown.outcomeRemoved()).isFalse();
        assertThat(Objects.requireNonNull(shown.outcome()).citations())
                .extracting(TrialCitationDTO::quote)
                .containsExactly(QUOTE);
    }

    /**
     * The review detail of a trial, which only the admin who started it reads, shows its content as a team review's
     * detail does: unavailable to a requester in the team while a restriction covers the submitter, and hidden to one
     * outside the team.
     */
    @Test
    void shouldWithholdTheRequestersReviewDetailOfATrialWhileARestrictionCoversTheSubmitter() {
        var version = submit(student, team, null);
        UUID trial = completed(started(trialOf(board(version), null)));
        assertThat(reviewDetail(trial).path("contentState").asString()).isEqualTo("SHOWN");

        UUID restriction = restrict(student);

        assertThat(reviewDetail(trial).path("contentState").asString()).isEqualTo("UNAVAILABLE");

        jdbc.update("DELETE FROM identity_restriction WHERE id = ?", restriction);

        assertThat(reviewDetail(trial).path("contentState").asString()).isEqualTo("SHOWN");
        leave();
        assertThat(reviewDetail(trial).path("contentState").asString()).isEqualTo("HIDDEN");
    }

    /**
     * The version can end by the database clock while the read checks attribution, as when an erasure clears the
     * attribution that withheld the trial. The read checks the version again after the attribution, so the trial
     * shows nothing it found.
     */
    @Test
    void shouldShowNothingThatATrialFoundWhenItsVersionEndsDuringTheAttributionCheck() {
        var version = submit(student, team, null);
        UUID trial = completed(started(trialOf(board(version), null)));
        var ended = new AtomicBoolean();
        doAnswer(call -> {
                    // The owner's connection commits the end on its own, after the read found the version available.
                    if (ended.compareAndSet(false, true))
                        owner.update(
                                "UPDATE team_item_version SET expires_at = clock_timestamp() WHERE id = ?",
                                version.versionId());
                    return call.callRealMethod();
                })
                .when(suppression)
                .suppressedSources(eq(workspace()), eq(BOARD.value()), anyCollection());

        var hidden = read(trial);

        assertThat(ended).isTrue();
        assertThat(hidden.outcome()).isNull();
        assertThat(hidden.outcomeRemoved()).isTrue();
    }

    /**
     * A trial shows only the report that the database holds after its checks, never the copy it loaded before them. An
     * erasure clears the report, then the attribution that the check reads, between the read's load and its check.
     */
    @Test
    void shouldShowNothingOfAReportThatIsClearedWhileTheTrialChecksItsSource() {
        var pullRequest = data.scenario();
        long workspaceId = pullRequest.workspace().getId();
        long source = Objects.requireNonNull(pullRequest.item().getSourceId());
        var author = data.pullRequestAuthor(pullRequest, IdentityProviderType.GITHUB);
        UUID trial = admissions.completedTrial(pullRequest, QUOTE);
        databaseTestUtils.erase(author.providerId(), author.userKey(), "");
        var cleared = new AtomicBoolean();
        doAnswer(call -> {
                    // The owner's connection commits both on its own, after the read loaded the trial.
                    if (cleared.compareAndSet(false, true)) {
                        owner.update("UPDATE review SET report = NULL WHERE id = ?", trial);
                        owner.update("UPDATE issue SET author_id = NULL WHERE id = ?", source);
                    }
                    return call.callRealMethod();
                })
                .when(suppression)
                .isSourceSuppressed(
                        eq(workspaceId), eq(pullRequest.item().getKind().value()), eq(source));

        var hidden = trials.get(
                workspaceId, trial, Objects.requireNonNull(pullRequest.account().getId()));

        assertThat(cleared).isTrue();
        assertThat(hidden.outcome()).isNull();
        assertThat(hidden.outcomeRemoved()).isTrue();
    }

    /**
     * The MCP tool sends only the report that its read holds after the content checks. A report cleared during those
     * checks, before the read reads it, sends no outcome and no detail.
     */
    @Test
    void shouldSendNoOutcomeOverMcpOfAReportClearedBeforeTheReadReadsIt() {
        var pullRequest = data.scenario();
        long workspaceId = pullRequest.workspace().getId();
        long source = Objects.requireNonNull(pullRequest.item().getSourceId());
        long account = Objects.requireNonNull(pullRequest.account().getId());
        jdbc.update("UPDATE account SET ai_choice = 'CLOUD', ai_choice_at = now() WHERE id = ?", account);
        UUID trial = admissions.completedTrial(pullRequest, QUOTE);
        var cleared = new AtomicBoolean();
        doAnswer(call -> {
                    // The owner's connection commits the clear on its own, during the content checks.
                    if (cleared.compareAndSet(false, true))
                        owner.update("UPDATE review SET report = NULL WHERE id = ?", trial);
                    return call.callRealMethod();
                })
                .when(suppression)
                .isSourceSuppressed(
                        eq(workspaceId), eq(pullRequest.item().getKind().value()), eq(source));

        var output = trialOverMcp(pullRequest, trial);

        assertThat(cleared).isTrue();
        assertThat(output.path("outcome").isNull()).isTrue();
        assertThat(output.path("outcomeRemoved").asBoolean()).isTrue();
        assertThat(output.path("detailWithheld").asBoolean()).isFalse();
        assertThat(output.path("citations").isNull()).isTrue();
        assertThat(output.toString()).doesNotContain(QUOTE);
    }

    /**
     * The AI choices are read for the report that the read returns, after that report. The person switches to in-house
     * only, and the running trial then stores its first report, both as the read reads the report: the MCP client gets
     * the outcome without its problems and citations.
     */
    @Test
    void shouldWithholdOverMcpTheDetailOfAFirstReportStoredAfterThePersonLeftCloud() {
        var pullRequest = data.scenario();
        long workspaceId = pullRequest.workspace().getId();
        long account = Objects.requireNonNull(pullRequest.account().getId());
        jdbc.update("UPDATE account SET ai_choice = 'CLOUD', ai_choice_at = now() WHERE id = ?", account);
        UUID trial = admissions.runningTrial(pullRequest, QUOTE);
        String report =
                owner.queryForObject("SELECT CAST(report AS text) FROM review WHERE id = ?", String.class, trial);
        owner.update("UPDATE review SET report = NULL WHERE id = ?", trial);
        var stored = new AtomicBoolean();
        doAnswer(call -> {
                    // The owner's connection commits both on its own, just before the read reads the report.
                    if (stored.compareAndSet(false, true)) {
                        owner.update(
                                "UPDATE account SET ai_choice = 'IN_HOUSE_ONLY', ai_choice_at = now() WHERE id = ?",
                                account);
                        owner.update("UPDATE review SET report = CAST(? AS jsonb) WHERE id = ?", report, trial);
                    }
                    return storedReport(trial);
                })
                .when(reviewRows)
                .findStoredReport(eq(workspaceId), eq(trial));

        var output = trialOverMcp(pullRequest, trial);

        assertThat(stored).isTrue();
        assertThat(output.path("outcome").asString()).isEqualTo("NOT_MET");
        assertThat(output.path("detailWithheld").asBoolean()).isTrue();
        assertThat(output.path("problems").isNull()).isTrue();
        assertThat(output.path("citations").isNull()).isTrue();
        assertThat(output.toString()).doesNotContain(QUOTE);
    }

    /**
     * An account that starts its erasure while the read reads the AI choices chose nothing that still counts. The MCP
     * client gets the outcome without its problems and citations.
     */
    @Test
    void shouldWithholdOverMcpTheDetailOfAPersonWhoseErasureStartsDuringTheRead() {
        var pullRequest = data.scenario();
        long workspaceId = pullRequest.workspace().getId();
        long account = Objects.requireNonNull(pullRequest.account().getId());
        jdbc.update("UPDATE account SET ai_choice = 'CLOUD', ai_choice_at = now() WHERE id = ?", account);
        UUID trial = admissions.completedTrial(pullRequest, QUOTE);
        var reportRead = new AtomicBoolean();
        doAnswer(call -> {
                    reportRead.set(true);
                    return storedReport(trial);
                })
                .when(reviewRows)
                .findStoredReport(eq(workspaceId), eq(trial));
        var erasing = new AtomicBoolean();
        doAnswer(call -> {
                    var suppressed = call.callRealMethod();
                    // The owner's connection commits the start of the erasure on its own, after the report read and the
                    // suppression read, and before the read reads the choice.
                    if (reportRead.get() && erasing.compareAndSet(false, true))
                        owner.update(
                                "UPDATE account SET status = 'DELETING', deleted_at = now() WHERE id = ?", account);
                    return suppressed;
                })
                .when(suppression)
                .isAccountSuppressed(eq(account));

        var output = trialOverMcp(pullRequest, trial);

        assertThat(erasing).isTrue();
        assertThat(output.path("outcome").asString()).isEqualTo("NOT_MET");
        assertThat(output.path("detailWithheld").asBoolean()).isTrue();
        assertThat(output.path("problems").isNull()).isTrue();
        assertThat(output.path("citations").isNull()).isTrue();
        assertThat(output.toString()).doesNotContain(QUOTE);
    }

    /**
     * The read confirms the report after it reads the AI choices. A report cleared after the read read it, while the
     * person switches to Cloud, shows nothing: no outcome and no detail.
     */
    @Test
    void shouldSendNoOutcomeOverMcpOfAReportClearedWhileTheAiChoicesAreRead() {
        var pullRequest = data.scenario();
        long workspaceId = pullRequest.workspace().getId();
        long account = Objects.requireNonNull(pullRequest.account().getId());
        jdbc.update("UPDATE account SET ai_choice = 'IN_HOUSE_ONLY', ai_choice_at = now() WHERE id = ?", account);
        UUID trial = admissions.completedTrial(pullRequest, QUOTE);
        var cleared = new AtomicBoolean();
        doAnswer(call -> {
                    var read = storedReport(trial);
                    // The owner's connection commits both on its own, after the read read the report.
                    if (cleared.compareAndSet(false, true)) {
                        owner.update("UPDATE review SET report = NULL WHERE id = ?", trial);
                        owner.update(
                                "UPDATE account SET ai_choice = 'CLOUD', ai_choice_at = now() WHERE id = ?", account);
                    }
                    return read;
                })
                .when(reviewRows)
                .findStoredReport(eq(workspaceId), eq(trial));

        var output = trialOverMcp(pullRequest, trial);

        assertThat(cleared).isTrue();
        assertThat(output.path("outcome").isNull()).isTrue();
        assertThat(output.path("outcomeRemoved").asBoolean()).isTrue();
        assertThat(output.path("detailWithheld").asBoolean()).isFalse();
        assertThat(output.path("citations").isNull()).isTrue();
        assertThat(output.toString()).doesNotContain(QUOTE);
    }

    /**
     * The team AI rule is read for the report that the read returns, after that report. The rule turns off as the read
     * reads the report: the MCP client gets neither the outcome nor its problems and citations.
     */
    @Test
    void shouldWithholdOverMcpTheOutcomeOfABoardReportOnceTheTeamAiRuleTurnsOffDuringTheRead() {
        var version = submit(student, team, null);
        UUID trial = completed(started(trialOf(board(version), null)));
        var turnedOff = new AtomicBoolean();
        doAnswer(call -> {
                    // The owner's connection commits the change on its own, just before the read reads the report.
                    if (turnedOff.compareAndSet(false, true))
                        owner.update("UPDATE workspace SET team_mentor_enabled = false WHERE id = ?", workspace());
                    return storedReport(trial);
                })
                .when(reviewRows)
                .findStoredReport(eq(workspace()), eq(trial));

        var output = trialOverMcp(course, trial);

        assertThat(turnedOff).isTrue();
        assertMcpWithheld(output);
    }

    /** The trial as the trial tools return it to the admin who started it, with its null fields. */
    private JsonNode trialOverMcp(Scenario scenario, UUID trial) {
        return McpTrialFixtures.response(
                mapper,
                trials.forClient(
                        scenario.workspace().getId(),
                        trial,
                        Objects.requireNonNull(scenario.account().getId())));
    }

    /**
     * Work of a kind that no owner attributes names no one whose restriction the read could check, so the trial shows
     * nothing it found. A trial starts only on a kind with an owner, and a team item keeps its kind, so the test moves
     * a completed trial onto a standing item of an unowned kind with an available version.
     */
    @Test
    void shouldShowNothingThatATrialFoundOfWorkThatNoOwnerAttributes() {
        long admin = Objects.requireNonNull(course.account().getId());
        UUID trial = completed(started(trialOf(board(submit(student, team, null)), null)));
        long unowned = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at)"
                        + " VALUES (?, ?, 'team.unowned', now()) RETURNING id",
                Long.class,
                workspace(),
                team));
        long item = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id, kind, source_id) VALUES (?, 'team.unowned', ?) RETURNING id",
                Long.class,
                workspace(),
                unowned));
        UUID version = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at, title) VALUES (?, ?, ?, 1, ?, now(), gen_random_uuid(),"
                        + " 'AVAILABLE', now() + interval '30 days', 'Cup return')",
                version,
                workspace(),
                unowned,
                student);
        jdbc.update("UPDATE review SET item_id = ?, item_version = ? WHERE id = ?", item, version.toString(), trial);

        assertThat(read(trial).outcome()).isNull();
        assertThat(trials.get(workspace(), trial, admin).outcome()).isNull();
    }

    @Test
    void shouldShowWhatATrialFoundOnlyToTheAdminWhoStartedIt() {
        var version = submit(student, team, null);
        UUID trial = completed(started(trialOf(board(version), null)));
        var outcome = Objects.requireNonNull(read(trial).outcome());
        assertThat(outcome.outcome()).isEqualTo(ResultOutcome.NOT_MET);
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
    void shouldCheckMembershipAgainWhenTheMcpResponseIsBuilt() {
        UUID id = completed(started(trialOf(board(submit(student, team, null)), null)));
        var visible = web(id);
        assertThat(visible.has("audience")).isFalse();
        assertThat(visible.toString()).contains(QUOTE, "board.json", "NOT_MET");
        assertThat(mcp(id).toString()).contains(QUOTE, "board.json", "NOT_MET");

        leave();

        assertMcpWithheld(mcp(id));
        assertWithheld(id);
        join(team, requester());
        assertThat(web(id).toString()).contains(QUOTE);
        assertThat(mcp(id).toString()).contains(QUOTE);
    }

    @Test
    void shouldWithholdTheSameFieldsWhenTheCourseStopsPermittingTeamWork() {
        UUID id = completed(started(trialOf(board(submit(student, team, null)), null)));
        jdbc.update("UPDATE workspace SET team_mentor_enabled = false WHERE id = ?", workspace());

        assertMcpWithheld(mcp(id));
        assertWithheld(id);
    }

    /** A refusal code of team work hints at the outcome, so it leaves with the outcome. */
    @Test
    void shouldWithholdTheRefusalOfATeamTrialFromAnAdminOutsideTheTeam() {
        UUID id = refused();
        var loaded = trials.get(workspace(), id, requester());
        assertThat(loaded.outcome()).isNull();
        assertThat(loaded.withheldReason()).isEqualTo(REFUSAL);

        leave();

        var body = mcp(id);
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
        var expectedMcp = withoutIdentity(mcp(refused));
        assertMcpWithheld(expectedMcp);
        for (UUID id : List.of(cleared, ended, kept)) {
            assertThat(withoutIdentity(mcp(id))).isEqualTo(expectedMcp);
        }
    }

    /**
     * A refusal judged the content of the work, so it leaves with that content. While the content is withheld, a
     * refused trial reads as one whose outcome was removed, never as one that found nothing.
     */
    @Test
    void shouldShowARefusedTrialOfAWithdrawnVersionAsOneWhoseOutcomeWasRemoved() {
        var first = submit(student, team, null);
        submit(student, team, first.itemId());
        UUID id = refused(board(first), first.versionId());
        var shown = web(id);
        assertThat(shown.path("withheldReason").asString()).isEqualTo(REFUSAL);
        assertThat(shown.path("outcomeRemoved").asBoolean()).isFalse();

        withdraw(first);

        var body = web(id);
        assertThat(body.path("outcomeRemoved").asBoolean()).isTrue();
        assertThat(body.hasNonNull("outcome")).isFalse();
        assertThat(body.hasNonNull("withheldReason")).isFalse();
        assertThat(body.toString()).doesNotContainIgnoringCase(REFUSAL);
        var overMcp = mcp(id);
        assertThat(overMcp.path("outcomeRemoved").asBoolean()).isTrue();
        assertThat(overMcp.toString()).doesNotContainIgnoringCase(REFUSAL);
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
        var notReadyMcpBefore = mcp(notReady);
        var failedMcpBefore = mcp(failed);
        assertThat(notReadyBefore.path("status").asString()).isEqualTo("PARTIAL");
        assertThat(notReadyBefore.path("stopReason").asString()).isEqualTo("READINESS_REFUSED");
        assertThat(notReadyBefore.path("withheldReason").asString()).isEqualTo("READINESS_REFUSED");
        assertThat(failedBefore.path("stopReason").asString()).isEqualTo("EXECUTION_FAILED");

        leave();

        assertThat(web(notReady)).isEqualTo(notReadyBefore);
        assertThat(web(failed)).isEqualTo(failedBefore);
        assertThat(mcp(notReady)).isEqualTo(notReadyMcpBefore);
        assertThat(mcp(failed)).isEqualTo(failedMcpBefore);
        assertThat(notReadyMcpBefore.path("status").asString()).isEqualTo("PARTIAL");
        assertThat(notReadyMcpBefore.path("withheldReason").asString()).isEqualTo("READINESS_REFUSED");
        assertThat(failedMcpBefore.path("stopReason").asString()).isEqualTo("EXECUTION_FAILED");
    }

    /** A trial of the board that ended without a result, as the stop of its run leaves it. */
    private UUID unmeasured(ReviewStatus status, ReviewStopReason stop) {
        return unmeasured(board(submit(student, team, null)), null, status, stop);
    }

    /** {@link #unmeasured(ReviewStatus, ReviewStopReason)} of the board's submitted {@code version}. */
    private UUID unmeasured(long board, @Nullable UUID version, ReviewStatus status, ReviewStopReason stop) {
        var running = started(trialOf(board, version));
        jdbc.update(
                "UPDATE review_item SET state = 'WITHHELD', reason = ? WHERE review_id = ?",
                ReviewWithholdings.unmeasured(stop).name(),
                running.id());
        close(running.id(), status, stop);
        return running.id();
    }

    /**
     * A run that measured nothing made no claim about the work, so withholding the work's content removes no outcome:
     * once its version is withdrawn, the trial reads as before, with its own reason, for a member and for an admin
     * outside the team.
     */
    @Test
    void shouldKeepWhyARunMeasuredNothingOnceItsVersionIsWithdrawn() {
        var first = submit(student, team, null);
        submit(student, team, first.itemId());
        UUID notReady =
                unmeasured(board(first), first.versionId(), ReviewStatus.PARTIAL, ReviewStopReason.READINESS_REFUSED);
        var before = web(notReady);
        var mcpBefore = mcp(notReady);
        assertThat(before.path("withheldReason").asString()).isEqualTo("READINESS_REFUSED");
        assertThat(before.path("outcomeRemoved").asBoolean(true)).isFalse();

        withdraw(first);

        assertThat(web(notReady)).isEqualTo(before);
        assertThat(mcp(notReady)).isEqualTo(mcpBefore);

        leave();

        assertThat(web(notReady)).isEqualTo(before);
        assertThat(mcp(notReady)).isEqualTo(mcpBefore);
    }

    /**
     * The board's source check runs as it runs for a team review result. A refusal of that check alone withholds what
     * the trial found, while the version still reads as available, and so does a board that the team removed. Each
     * shows it again once the check permits the board.
     */
    @Test
    void shouldShowNothingThatATrialFoundWhileTheBoardsSourceCheckRefusesIt() {
        var version = submit(student, team, null);
        UUID id = completed(started(trialOf(board(version), null)));
        assertThat(Objects.requireNonNull(read(id).outcome()).citations())
                .extracting(TrialCitationDTO::quote)
                .containsExactly(QUOTE);

        doReturn(false).when(boardSource).permits(any(), any());
        var refused = read(id);
        assertThat(refused.outcome()).isNull();
        assertThat(refused.outcomeRemoved()).isTrue();
        doCallRealMethod().when(boardSource).permits(any(), any());
        assertThat(read(id).outcome()).isNotNull();

        assertThat(owner.update(
                        "UPDATE team_item SET removed_at = now() WHERE workspace_id = ? AND id = ?",
                        workspace(),
                        version.itemId()))
                .isOne();
        var removed = read(id);
        assertThat(removed.outcome()).isNull();
        assertThat(removed.outcomeRemoved()).isTrue();
        assertThat(owner.update(
                        "UPDATE team_item SET removed_at = NULL WHERE workspace_id = ? AND id = ?",
                        workspace(),
                        version.itemId()))
                .isOne();
        assertThat(read(id).outcome()).isNotNull();
    }

    /**
     * A run that measured nothing keeps its stop once an erasure removed its membership, and loses only the withheld
     * reason that the membership held: closure withheld its practice, so no outcome reads as removed, for a member and
     * for an admin outside the team.
     */
    @Test
    void shouldKeepTheStopAndDropTheWithheldReasonOfARunThatMeasuredNothingOnceItsMembershipIsErased() {
        var bodies = new HashMap<UUID, List<JsonNode>>();
        for (var stop : List.of(ReviewStopReason.READINESS_REFUSED, ReviewStopReason.EXECUTION_INCOMPLETE)) {
            UUID unmeasured = unmeasured(ReviewStatus.PARTIAL, stop);
            var before = web(unmeasured);
            assertThat(before.path("withheldReason").asString()).isNotEmpty();
            assertThat(owner.update("DELETE FROM review_item WHERE review_id = ?", unmeasured))
                    .isOne();

            var body = web(unmeasured);
            var overMcp = mcp(unmeasured);
            for (var shown : List.of(body, overMcp)) {
                assertThat(shown.path("status").asString())
                        .isEqualTo(before.path("status").asString())
                        .isEqualTo("PARTIAL");
                assertThat(shown.path("stopReason").asString()).isEqualTo(stop.name());
                assertThat(shown.path("withheldReason").isNull()).isTrue();
                assertThat(shown.path("outcomeRemoved").asBoolean(true))
                        .as("%s", stop)
                        .isFalse();
            }
            bodies.put(unmeasured, List.of(body, overMcp));
        }

        leave();

        bodies.forEach((id, shown) -> {
            assertThat(web(id)).isEqualTo(shown.get(0));
            assertThat(mcp(id)).isEqualTo(shown.get(1));
        });
    }

    /**
     * A trial whose membership an erasure removed reads as a removed outcome when its run produced a candidate: one that
     * admission stored and the erasure cleared, also when the run ended as PARTIAL after it sealed that outcome, and one
     * that admission refused. An admin outside the team reads each of them as a trial whose report was cleared.
     */
    @Test
    void shouldReadAsARemovedOutcomeOnceAnErasureRemovesTheMembershipOfATrialThatFoundOne() {
        UUID complete = sealed(started(trialOf(board(submit(student, team, null)), null)), null);
        close(complete, ReviewStatus.COMPLETE, null);
        var sealedThenFailed = new HashMap<ReviewStopReason, UUID>();
        for (var stop : List.of(
                ReviewStopReason.PREPARATION_FAILED,
                ReviewStopReason.EXECUTION_FAILED,
                ReviewStopReason.EVIDENCE_TOO_LARGE,
                ReviewStopReason.AUTHORITY_CHANGED,
                ReviewStopReason.TIMED_OUT)) {
            UUID id = sealed(started(trialOf(board(submit(student, team, null)), null)), null);
            close(id, ReviewStatus.PARTIAL, stop);
            sealedThenFailed.put(stop, id);
        }
        var trials = new ArrayList<UUID>(sealedThenFailed.values());
        trials.add(complete);
        for (UUID id : trials) {
            assertThat(read(id).outcome()).isNotNull();
            assertThat(owner.update("DELETE FROM review_item WHERE review_id = ?", id))
                    .isOne();
            assertThat(owner.update("UPDATE review SET report = NULL WHERE id = ?", id))
                    .isOne();
        }
        UUID refused = refused();
        assertThat(web(refused).path("withheldReason").asString()).isEqualTo(REFUSAL);
        assertThat(owner.update("DELETE FROM review_item WHERE review_id = ?", refused))
                .isOne();
        trials.add(refused);
        UUID cleared = completed(started(trialOf(board(submit(student, team, null)), null)));
        assertThat(owner.update("UPDATE review SET report = NULL WHERE id = ?", cleared))
                .isOne();
        for (UUID id : trials) {
            assertThat(web(id).path("outcomeRemoved").asBoolean())
                    .as("web %s", id)
                    .isTrue();
            assertThat(mcp(id).path("outcomeRemoved").asBoolean())
                    .as("MCP %s", id)
                    .isTrue();
        }
        assertThat(web(refused).path("withheldReason").isNull()).isTrue();
        assertThat(web(complete).path("status").asString()).isEqualTo("COMPLETE");
        UUID failed = Objects.requireNonNull(sealedThenFailed.get(ReviewStopReason.EXECUTION_FAILED));
        assertThat(web(failed).path("stopReason").asString()).isEqualTo("EXECUTION_FAILED");

        leave();

        var outsider = withoutIdentity(web(cleared));
        var outsiderMcp = withoutIdentity(mcp(cleared));
        assertThat(outsider.path("status").asString()).isEqualTo("COMPLETE");
        assertThat(outsider.path("withheldReason").asString()).isEqualTo("RESULT_WITHHELD");
        for (UUID id : trials) {
            assertThat(withoutIdentity(web(id))).as("web %s", id).isEqualTo(outsider);
            assertThat(withoutIdentity(mcp(id))).as("MCP %s", id).isEqualTo(outsiderMcp);
        }
    }

    /**
     * An erasure admitted while the read reads the report froze the report that the read holds, either on the trial
     * row or on the trial's review job: the read checks both freezes again after the report, and shows nothing it found
     * on the web and over MCP. Once the erasure ends, the outcome shows again.
     */
    @ParameterizedTest
    @ValueSource(strings = {"trial", "review_job"})
    void shouldShowNothingThatATrialFoundWhenAnErasureFreezesItWhileTheReadReadsTheReport(String store) {
        var pullRequest = data.scenario();
        long workspaceId = pullRequest.workspace().getId();
        long account = Objects.requireNonNull(pullRequest.account().getId());
        jdbc.update("UPDATE account SET ai_choice = 'CLOUD', ai_choice_at = now() WHERE id = ?", account);
        UUID trial = admissions.completedTrial(pullRequest, QUOTE);
        UUID row = store.equals("trial")
                ? trial
                : Objects.requireNonNull(
                        owner.queryForObject("SELECT job_id FROM review_item WHERE review_id = ?", UUID.class, trial));
        var requests = new ArrayList<UUID>();
        var freezeOnRead = new AtomicBoolean();
        doAnswer(call -> {
                    // The owner's connection commits the freeze on its own, after the content checks passed.
                    if (freezeOnRead.compareAndSet(true, false)) {
                        UUID request = UUID.randomUUID();
                        owner.update(
                                "INSERT INTO person_data_request(id, state, created_at, expires_at, version,"
                                        + " selections_json, counts_json, completed_json) VALUES (?, 'ERASING', now(),"
                                        + " now() + interval '1 day', 0, ?, '{}', '{}')",
                                request,
                                "{\"" + store + "\":{\"rows\":[{\"columns\":{\"id\":\"" + row + "\"}}]}}");
                        requests.add(request);
                    }
                    return storedReport(trial);
                })
                .when(reviewRows)
                .findStoredReport(eq(workspaceId), eq(trial));

        freezeOnRead.set(true);
        var withheld = trials.get(workspaceId, trial, account);
        assertThat(requests).hasSize(1);
        assertThat(withheld.outcome()).isNull();
        assertThat(withheld.outcomeRemoved()).isTrue();
        end(requests);
        assertThat(trials.get(workspaceId, trial, account).outcome()).isNotNull();

        freezeOnRead.set(true);
        var overMcp = trialOverMcp(pullRequest, trial);
        assertThat(requests).hasSize(2);
        assertThat(overMcp.path("outcome").isNull()).isTrue();
        assertThat(overMcp.path("outcomeRemoved").asBoolean()).isTrue();
        assertThat(overMcp.toString()).doesNotContain(QUOTE);
        end(requests);
        assertThat(trialOverMcp(pullRequest, trial).toString()).contains(QUOTE);
    }

    /**
     * A report that an erasure clears after the read read it, and before the read confirms it, shows nothing: the read
     * confirms that the report is still stored before it shows it. That holds also for a clear while the read reads who
     * may read the report.
     */
    @Test
    void shouldShowNothingOfAReportClearedAfterTheReadReadIt() {
        var pullRequest = data.scenario();
        long workspaceId = pullRequest.workspace().getId();
        long account = Objects.requireNonNull(pullRequest.account().getId());
        jdbc.update("UPDATE account SET ai_choice = 'CLOUD', ai_choice_at = now() WHERE id = ?", account);
        UUID trial = admissions.completedTrial(pullRequest, QUOTE);
        String report =
                owner.queryForObject("SELECT CAST(report AS text) FROM review WHERE id = ?", String.class, trial);
        var clearOnRead = new AtomicBoolean();
        var reportRead = new AtomicBoolean();
        doAnswer(call -> {
                    var read = storedReport(trial);
                    reportRead.set(true);
                    // The owner's connection commits the clear on its own, after the read read the report.
                    if (clearOnRead.compareAndSet(true, false))
                        assertThat(owner.update("UPDATE review SET report = NULL WHERE id = ?", trial))
                                .isOne();
                    return read;
                })
                .when(reviewRows)
                .findStoredReport(eq(workspaceId), eq(trial));

        clearOnRead.set(true);
        var withheld = trials.get(workspaceId, trial, account);
        assertThat(clearOnRead).isFalse();
        assertThat(withheld.outcome()).isNull();
        assertThat(withheld.outcomeRemoved()).isTrue();
        owner.update("UPDATE review SET report = CAST(? AS jsonb) WHERE id = ?", report, trial);
        assertThat(trials.get(workspaceId, trial, account).outcome()).isNotNull();

        clearOnRead.set(true);
        var overMcp = trialOverMcp(pullRequest, trial);
        assertThat(clearOnRead).isFalse();
        assertThat(overMcp.path("outcome").isNull()).isTrue();
        assertThat(overMcp.path("outcomeRemoved").asBoolean()).isTrue();
        assertThat(overMcp.toString()).doesNotContain(QUOTE);

        owner.update("UPDATE review SET report = CAST(? AS jsonb) WHERE id = ?", report, trial);
        reportRead.set(false);
        var clearInRules = new AtomicBoolean(true);
        doAnswer(call -> {
                    // The owner's connection commits the clear on its own, while the read reads the person's choice.
                    if (reportRead.get() && clearInRules.compareAndSet(true, false))
                        assertThat(owner.update("UPDATE review SET report = NULL WHERE id = ?", trial))
                                .isOne();
                    return call.callRealMethod();
                })
                .when(suppression)
                .isAccountSuppressed(eq(account));
        var clearedWhileRulesRead = trials.get(workspaceId, trial, account);
        assertThat(clearInRules).isFalse();
        assertThat(clearedWhileRulesRead.outcome()).isNull();
        assertThat(clearedWhileRulesRead.outcomeRemoved()).isTrue();
    }

    /** Ends the erasure requests as an erasure completes, which ends their freezes. */
    private void end(List<UUID> requests) {
        for (UUID request : requests)
            owner.update("UPDATE person_data_request SET state = 'COMPLETE' WHERE id = ?", request);
    }

    /**
     * An erasure that froze a board trial's report withholds what the trial found after retention deleted its review
     * job, which clears the members' job ids. The trial shows it again once the request ends.
     */
    @Test
    void shouldShowNothingThatATrialFoundWhileAnErasureFreezesItsReportAfterItsJobIsGone() {
        UUID id = completed(started(trialOf(board(submit(student, team, null)), null)));
        owner.update("UPDATE review_item SET job_id = NULL WHERE review_id = ?", id);
        assertThat(read(id).outcome()).isNotNull();
        UUID request = UUID.randomUUID();
        owner.update(
                "INSERT INTO person_data_request(id, state, created_at, expires_at, version, selections_json,"
                        + " counts_json, completed_json) VALUES (?, 'ERASING', now(), now() + interval '1 day', 0, ?,"
                        + " '{}', '{}')",
                request,
                "{\"trial\":{\"rows\":[{\"columns\":{\"id\":\"" + id + "\"}}]}}");

        var withheld = read(id);
        assertThat(withheld.outcome()).isNull();
        assertThat(withheld.outcomeRemoved()).isTrue();
        assertThat(mcp(id).toString()).doesNotContain(QUOTE);

        end(List.of(request));

        assertThat(read(id).outcome()).isNotNull();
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
        assertThat(mcp(running).path("nextStep").isNull()).isTrue();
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
        return refused(board(submit(student, team, null)), null);
    }

    /** {@link #refused()} of the board's submitted {@code version}; null tries the newest. */
    private UUID refused(long board, @Nullable UUID version) {
        var running = started(trialOf(board, version));
        jdbc.update("UPDATE review_item SET state = 'WITHHELD', reason = ? WHERE review_id = ?", REFUSAL, running.id());
        close(running.id(), ReviewStatus.PARTIAL, ReviewTermination.unmeasuredReason(Set.of(REFUSAL)));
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

    private JsonNode mcp(UUID id) {
        return McpTrialFixtures.response(mapper, trials.forClient(workspace(), id, requester()));
    }

    private void assertWithheld(UUID id) {
        assertWithheldBody(web(id));
        assertThat(trials.forClient(workspace(), id, requester()).mayReadDetail())
                .isFalse();
        assertMcpWithheld(mcp(id));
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
        assertNoAnswer(mcp(id));

        leave();

        assertNoAnswer(web(id));
        assertNoAnswer(mcp(id));
    }

    /**
     * Admission refused the Not met that the answers decided, because the capture left content out that could hold
     * the answer. The no it rests on must not read as a claim about the work.
     */
    @Test
    void shouldShowNoAnswerOfAResultThatAdmissionRefused() {
        UUID id = withheld(
                started(trialOf(board(submit(student, team, null)), null)), "source_unavailable", DECIDED_AT_SECOND);

        var body = web(id);
        assertThat(body.path("withheldReason").asString()).isEqualTo("source_unavailable");
        assertNoAnswer(body);
        assertNoAnswer(mcp(id));
    }

    /** The answers go out with the outcome that admission accepted, while the requester may read it, and only then. */
    @Test
    void shouldShowTheAnswersWithAnAcceptedOutcomeWhileTheRequesterMayReadIt() {
        UUID id = completed(started(trialOf(board(submit(student, team, null)), null)), DECIDED_AT_SECOND);

        var body = web(id);
        assertThat(body.path("questions").size()).isEqualTo(2);
        assertThat(body.path("questions").path(0).path("summary").asString()).isEqualTo(ANSWERED);
        assertThat(body.path("questions").path(1).path("answer").asString()).isEqualTo("NO");
        var client = mcp(id);
        assertThat(client.path("questions").path(0).path("claim").asString()).isEqualTo(ANSWERED);

        leave();

        assertNoAnswer(web(id));
        assertNoAnswer(mcp(id));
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
        var started = started(trialOf(board(version), null));
        UUID trial = started.id();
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
        // The claim cancels the trial before any model call; the test stores a report to read the rule for it.
        sealed(started, null);
        assertThat(trials.forClient(workspace(), trial, admin).mayReadDetail()).isFalse();

        // Each member's own choice does not decide the team's shared work; the team rule does.
        jdbc.update("UPDATE account SET ai_choice = 'NO_AI', ai_choice_at = now() WHERE id = ?", student);
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", workspace());
        assertThat(aiPolicy.refusesTeamWork(workspace(), trial)).isFalse();
        assertThat(trials.forClient(workspace(), trial, admin).mayReadDetail()).isTrue();
        // Another admin did not start this trial.
        assertThatThrownBy(() -> trials.forClient(workspace(), trial, admin()))
                .isInstanceOf(EntityNotFoundException.class);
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

    /** A stopped practice is reviewed by nobody, so a version copied from it cannot be tried until that changes. */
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
        return http.post()
                .uri("/workspaces/" + course.workspace().getWorkspaceSlug() + "/practice-trials")
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(course)))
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
        sealed(trial, answers);
        close(trial.id(), ReviewStatus.COMPLETE, null);
        return trial.id();
    }

    /** Stores the trial's outcome as admission stores it: the membership is tried, and the report holds the outcome. */
    private UUID sealed(TrialDTO trial, @Nullable List<QuestionAnswer> answers) {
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
                "UPDATE review SET admitted_at = now(), report = CAST(? AS jsonb) WHERE id = ?",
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

    /**
     * Ends the trial through the closure that ends every review, which decides its practice from the membership. The run
     * started the practice before it ended.
     */
    private void close(UUID trial, ReviewStatus status, @Nullable ReviewStopReason stop) {
        jdbc.update(
                "UPDATE review_practice SET status = 'RUNNING' WHERE review_id = ? AND status IN ('QUEUED', 'READY')",
                trial);
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(
                        tx -> closure.close(reviewRows.findById(trial).orElseThrow(), status, stop, Instant.now()));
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

    /** The review detail of the trial, as the admin who started it reads it. */
    private JsonNode reviewDetail(UUID trial) {
        String body = Objects.requireNonNull(http.get()
                .uri("/workspaces/" + course.workspace().getWorkspaceSlug() + "/practices/reviews/" + trial)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(course)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
        return mapper.readTree(body);
    }

    /** Restricts the account as an erasure does, through an identity link of the account. */
    private UUID restrict(long account) {
        long provider = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO identity_provider(type, server_url) VALUES ('GITLAB', ?) RETURNING id",
                Long.class,
                "https://trial-source.example.test"));
        String subject = "student-" + account;
        jdbc.update(
                "INSERT INTO identity(account_id, provider_id, provider_user_key, linked_via) VALUES (?, ?, ?, 'MANUAL')",
                account,
                provider,
                subject);
        return databaseTestUtils.erase(provider, subject, "");
    }

    private TrialDTO started(Map<String, String> body) {
        return Objects.requireNonNull(start(body)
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

    /** The trial's report as the database holds it now, read on the owner's connection. */
    private Optional<String> storedReport(UUID trial) {
        return Optional.ofNullable(
                owner.queryForObject("SELECT CAST(report AS text) FROM review WHERE id = ?", String.class, trial));
    }
}
