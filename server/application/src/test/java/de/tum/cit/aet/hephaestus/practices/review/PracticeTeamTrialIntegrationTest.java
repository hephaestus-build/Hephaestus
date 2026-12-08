package de.tum.cit.aet.hephaestus.practices.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agent.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.agent.job.ReviewRuntimeQueryAdapter;
import de.tum.cit.aet.hephaestus.agent.job.ReviewRuntimeRepository;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.evidence.ElementAnchor;
import de.tum.cit.aet.hephaestus.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.integration.core.item.Item;
import de.tum.cit.aet.hephaestus.integration.core.item.ItemRepository;
import de.tum.cit.aet.hephaestus.integration.core.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.CaptureRoute;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.Draft;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.Sender;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.Submitted;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.TrialDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.TrialLimitationDTO;
import de.tum.cit.aet.hephaestus.practices.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.practices.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.practices.spi.CitationProof;
import de.tum.cit.aet.hephaestus.practices.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.practices.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.practices.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.practices.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.practices.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.practices.spi.ModelKind;
import de.tum.cit.aet.hephaestus.practices.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.practices.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.practices.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.ResultStore;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewTimingFactsQuery;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.practices.spi.Severity;
import de.tum.cit.aet.hephaestus.practices.spi.StateBasis;
import de.tum.cit.aet.hephaestus.practices.trace.ItemTraceRepository;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.ErrorResponseException;

/**
 * A trial of a pinned submitted version of team work (ADR 0165, amendment of 2026-12-06): it reviews exactly that
 * version, stays operational, runs the admission checks of a real review, and its read returns what a benchmark scores.
 * Nothing reaches the team.
 */
class PracticeTeamTrialIntegrationTest extends AbstractResultAdmissionIntegrationTest {
    private static final ItemKind BOARD = new ItemKind("team.board");
    private static final SourceKind ELEMENTS = new SourceKind("team.work.elements");
    private static final String BOARD_DOCUMENT = """
            {"normalizer":"figma-selection/1","elements":[\
            {"id":"1:1","kind":"sticky","parent":null,"text":"Return the cup at any counter"}],\
            "limitations":[{"code":"HIDDEN","count":2}]}""";

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    WebTestClient http;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TeamSubmissions submissions;

    @Autowired
    ItemRepository items;

    @Autowired
    ResultStore store;

    @Autowired
    ReviewJobRepository jobs;

    @Autowired
    ReviewRuntimeRepository runtimeRows;

    Scenario scenario;
    UUID team;
    Submitted submitted;
    Item board;
    long student;
    long outsider;

    @Autowired
    PracticeTrialService trials;

    @Autowired
    ReviewSummaryQueryService summaries;

    @Autowired
    ItemTraceRepository itemTraces;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario(BOARD, DefinitionTestFixtures.teamBoard());
        long workspace = scenario.workspace().getId();
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", workspace);
        student = Objects.requireNonNull(data.member(workspace).getId());
        // An admin outside the team: the admin role alone reads no team content (ADR 0165, amendment of 2026-12-06).
        outsider = Objects.requireNonNull(data.member(workspace).getId());
        jdbc.update(
                "UPDATE membership SET role = 'ADMIN' WHERE workspace_id = ? AND account_id = ?", workspace, outsider);
        team = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                team,
                workspace);
        // The scenario's admin coaches the team, so it is a member and reads what members read.
        for (long account :
                List.of(student, Objects.requireNonNull(scenario.account().getId())))
            jdbc.update(
                    "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                            + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                    workspace,
                    team,
                    account);
        submitted = submissions.submit(
                new Sender(workspace, team, student),
                CaptureRoute.PLUGIN_CAPTURE,
                new Draft(
                        null,
                        BOARD,
                        "figma-selection/1",
                        BOARD_DOCUMENT.getBytes(StandardCharsets.UTF_8),
                        "Cup return",
                        null,
                        null),
                UUID.randomUUID());
        long boardItem = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM item WHERE workspace_id = ? AND kind = 'team.board' AND source_id = ?",
                Long.class,
                workspace,
                submitted.itemId()));
        board = items.findById(boardItem).orElseThrow();
        // The run's cost and calls come from the real jobs and usage ledger; the copy authority and the bound model are
        // the review runtime's, which this test does not run.
        var real = new ReviewRuntimeQueryAdapter(jobs, runtimeRows, mock(ReviewTimingFactsQuery.class));
        doAnswer(delegatesTo(real)).when(runtime).runtime(anyLong(), any());
        doAnswer(delegatesTo(real)).when(runtime).jobCounts(anyLong(), any());
        doAnswer(delegatesTo(real)).when(runtime).activeJobIds(anyLong(), any());
        doAnswer(delegatesTo(real)).when(runtime).unsettledJobIds(anyLong(), any());
        doAnswer(delegatesTo(real)).when(runtime).usage(anyLong(), any());
        doAnswer(delegatesTo(real)).when(runtime).usageByReview(anyLong(), any());
        when(custody.find(anyLong(), anyList()))
                .thenAnswer(call -> new HistoryCustody(true, false, List.of(), List.of(), call.getArgument(1)));
        when(budget.canRequest(anyLong(), any(), any())).thenReturn(true);
        when(models.models(eq(workspace), anyList()))
                .thenReturn(List.of(new BoundModelSlot(
                        "review",
                        ModelKind.CHAT,
                        new FrozenModel("instance:1", "OPENAI_COMPLETIONS", "test-model", null, Map.of()))));
    }

    /**
     * An admin who is a member of the team starts the trial. It pins the version that it names and stays operational:
     * team members never see it.
     */
    @Test
    void shouldRecordATrialOfThePinnedSubmittedVersionForAdminsOnly() {
        var trial = start(trialOfBoard(submitted.versionId().toString()))
                .expectStatus()
                .is2xxSuccessful()
                .expectBody(TrialDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(trial).isNotNull();
        var row = jdbc.queryForMap(
                "SELECT origin, audience, audience_team_id, version_kind, item_version, item_id FROM review WHERE id = ?",
                trial.id());
        assertThat(row)
                .containsEntry("origin", "TRIAL")
                .containsEntry("audience", "OPERATIONAL")
                .containsEntry("audience_team_id", null)
                .containsEntry("version_kind", "SUBMITTED_VERSION")
                .containsEntry("item_version", submitted.versionId().toString())
                .containsEntry("item_id", board.getId());
        assertNothingReachedTheTeam(trial.id());
    }

    /** A gone version refuses the trial with its reason; no trial falls back to the latest version. */
    @Test
    void shouldRefuseATrialOfAVersionThatIsGone() {
        jdbc.update(
                "UPDATE team_item_version SET expires_at = now() - interval '1 second' WHERE id = ?",
                submitted.versionId());

        start(trialOfBoard(submitted.versionId().toString()))
                .expectStatus()
                .isEqualTo(422)
                .expectBody()
                .jsonPath("$.withheldReason")
                .isEqualTo("ITEM_REMOVED");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM review WHERE workspace_id = ? AND origin = 'TRIAL'",
                        Long.class,
                        scenario.workspace().getId()))
                .isZero();
    }

    /**
     * An admin outside the team neither starts a trial of its work nor reads one, on the web route or through the read
     * that the MCP trial tools use. The refusal is the same for an available and a gone version, so it says nothing
     * about the team's versions. A team member who is no admin reads no trial at all.
     */
    @Test
    void shouldRefuseAnAdminOutsideTheTeamAtStartAndAtRead() {
        assertTeamWorkNotReadable(start(trialOfBoard(submitted.versionId().toString()), outsider));
        jdbc.update(
                "UPDATE team_item_version SET expires_at = now() - interval '1 second' WHERE id = ?",
                submitted.versionId());
        assertTeamWorkNotReadable(start(trialOfBoard(submitted.versionId().toString()), outsider));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM review WHERE workspace_id = ? AND origin = 'TRIAL'",
                        Long.class,
                        scenario.workspace().getId()))
                .isZero();

        var pending = pendingTrial();
        admit(pending, anchored());
        assertTeamWorkNotReadable(http.get()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practice-trials/"
                        + pending.review().getId())
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + outsider))
                .exchange());
        assertTeamWorkRefused(
                () -> trials.get(scenario.workspace().getId(), pending.review().getId(), outsider));
        http.get()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practice-trials/"
                        + pending.review().getId())
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + student))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.outcome")
                .doesNotExist();
        // The admin who is a member reads it.
        assertThat(read(pending.review().getId()).outcome()).isNotNull();
    }

    /**
     * An admin who leaves the team loses its trials at once: the read refuses them, on the web route and through the
     * read that the MCP trial tools make, and no new trial of its work starts.
     */
    @Test
    void shouldRefuseAnAdminWhoLeftTheTeamAtOnce() {
        long admin = Objects.requireNonNull(scenario.account().getId());
        var pending = pendingTrial();
        admit(pending, anchored());
        assertThat(read(pending.review().getId()).outcome()).isNotNull();

        http.delete()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/team-projects/" + team
                        + "/members/me")
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + admin))
                .exchange()
                .expectStatus()
                .isNoContent();

        assertTeamWorkNotReadable(http.get()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practice-trials/"
                        + pending.review().getId())
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + admin))
                .exchange());
        assertTeamWorkNotReadable(start(trialOfBoard(submitted.versionId().toString()), admin));
        // get_practice_trial reads through this call with the caller's account, and try_practice reads its trial so.
        // try_practice starts through the same start as the web route, which refuses before it asks for a version.
        assertTeamWorkRefused(
                () -> trials.get(scenario.workspace().getId(), pending.review().getId(), admin));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM review WHERE workspace_id = ? AND origin = 'TRIAL'",
                        Long.class,
                        scenario.workspace().getId()))
                .as("only the trial from before the leave")
                .isOne();
    }

    /**
     * The shared review reads leave out every team trial, for every reader: the list, its count, the detail, the
     * item's trace and the queue's head, on the web routes and as list_reviews and get_review read them. A trial of
     * GitHub work stays in them.
     */
    @Test
    void shouldLeaveTeamTrialsOutOfTheSharedReviewReads() {
        var teamTrial = pendingTrial();
        admit(teamTrial, anchored());
        var other = data.onOtherWork(scenario, new ItemKind("scm.pull_request"), 4242L);
        var scmTrial = admissions.pending(
                other,
                "head-sha",
                ReviewOrigin.TRIAL,
                ReviewVersionKind.ITEM_REVISION,
                ReviewAudience.OPERATIONAL,
                null);
        doAnswer(delegatesTo(new ReviewRuntimeQueryAdapter(jobs, runtimeRows, mock(ReviewTimingFactsQuery.class))))
                .when(runtime)
                .queue(anyLong(), any(), anyInt());
        long workspace = scenario.workspace().getId();
        String reviews = "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews";

        http.get()
                .uri(reviews)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[?(@.id == '" + scmTrial.review().getId() + "')]")
                .exists()
                .jsonPath("$.content[?(@.id == '" + teamTrial.review().getId() + "')]")
                .doesNotExist();
        http.get()
                .uri(reviews + "/" + teamTrial.review().getId())
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange()
                .expectStatus()
                .isNotFound();
        http.get()
                .uri(reviews + "/queue")
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.head[?(@.reviewId == '" + teamTrial.review().getId() + "')].item.label")
                .isEqualTo(List.of(ReviewContentStates.WITHHELD_LABEL));

        // list_reviews and get_review read through the same service.
        var everything = new ReviewFilterParams(null, null, null, null, null, null, null, null, null, null);
        assertThat(summaries
                        .list(workspace, everything.validated(), PageRequest.of(0, 25))
                        .getContent())
                .extracting(ReviewSummaryDTO::id)
                .contains(scmTrial.review().getId())
                .doesNotContain(teamTrial.review().getId());
        long all = Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM review WHERE workspace_id = ?", Long.class, workspace));
        assertThat(summaries.count(workspace, everything.validated()))
                .as("every review but the team trial")
                .isEqualTo(all - 1);
        assertThatThrownBy(() -> summaries.detail(workspace, teamTrial.review().getId()))
                .isInstanceOf(EntityNotFoundException.class);
        assertThat(summaries.detail(workspace, scmTrial.review().getId()).id())
                .isEqualTo(scmTrial.review().getId());
        assertThat(itemTraces.reviewsForItem(workspace, board.getId())).isEmpty();
    }

    private static void assertTeamWorkRefused(ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        ErrorResponseException.class,
                        refused -> assertThat(refused.getBody().getType())
                                .isEqualTo(ProblemType.TEAM_WORK_NOT_READABLE.uri()));
    }

    private static void assertTeamWorkNotReadable(WebTestClient.ResponseSpec response) {
        response.expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.TEAM_WORK_NOT_READABLE.uri().toString())
                .jsonPath("$.detail")
                .value(String.class, detail -> assertThat(detail).contains("synthetic or demo team"))
                .jsonPath("$.outcome")
                .doesNotExist()
                .jsonPath("$.withheldReason")
                .doesNotExist();
    }

    /** Team work names its version, and other work names none. */
    @Test
    void shouldRefuseATrialOfTeamWorkWithoutAVersionAndAVersionForOtherWork() {
        var withoutVersion = new HashMap<>(trialOfBoard(submitted.versionId().toString()));
        withoutVersion.remove("itemVersion");
        start(withoutVersion).expectStatus().isEqualTo(422).expectBody(Void.class);

        var other = data.onOtherWork(scenario, new ItemKind("scm.pull_request"), 4242L);
        start(Map.of(
                        "practiceSlug",
                        scenario.practice().getSlug(),
                        "itemId",
                        other.item().getId().toString(),
                        "itemVersion",
                        submitted.versionId().toString()))
                .expectStatus()
                .isEqualTo(422)
                .expectBody(Void.class);
    }

    /**
     * Admission keeps the trial's candidate in its report with the element that each citation resolved to, and the read
     * returns it with the run's facts. Nothing reaches a destination.
     */
    @Test
    void shouldKeepATeamCandidateWithItsElementsAndReturnItInTheRead() {
        var pending = pendingTrial();

        var receipt = admit(pending, anchored());

        assertThat(receipt.resultIds()).isEmpty();
        assertThat(receipt.withheldItems()).isEmpty();
        var read = read(pending.review().getId());
        assertThat(read.withheldReason()).isNull();
        assertThat(Objects.requireNonNull(read.outcome()).problems())
                .singleElement()
                .satisfies(problem -> assertThat(problem.citations())
                        .singleElement()
                        .satisfies(citation -> {
                            assertThat(citation.elementId()).isEqualTo("1:1");
                            assertThat(citation.elementLabel()).isEqualTo("Return the cup at any counter");
                        }));
        // The version's own snapshot counts each kind of limitation; the version never changes.
        assertThat(Objects.requireNonNull(read.run()).limitations())
                .containsExactly(new TrialLimitationDTO("HIDDEN", 2));
        assertThat(read.cost()).as("unknown while the trial runs").isNull();
        assertNothingReachedTheTeam(pending.review().getId());
    }

    /** A finished trial reports what its calls cost, summed from the usage ledger, with the currency. */
    @Test
    void shouldReportTheSummedCostOfAFinishedTrialWithItsCurrency() {
        var pending = pendingTrial();
        admit(pending, anchored());
        pricedCall(pending, "0.0125");
        pricedCall(pending, "0.0300");

        assertThat(read(pending.review().getId()).cost())
                .as("unknown while the trial runs")
                .isNull();

        jdbc.update(
                "UPDATE review SET status = 'COMPLETE', completed_at = now() WHERE id = ?",
                pending.review().getId());
        var finished = read(pending.review().getId());
        var cost = Objects.requireNonNull(finished.cost());
        assertThat(cost.amount()).isEqualByComparingTo(new BigDecimal("0.0425"));
        assertThat(cost.currency()).isEqualTo("USD");
        assertThat(cost.includesUpperBound())
                .as("both calls ended with a measured price")
                .isFalse();
        // The recorded model is the one that the ledger charged, not one that the provider reported.
        assertThat(Objects.requireNonNull(finished.run()).recordedModels()).containsExactly("test-model");
    }

    /** A citation that resolves to no element is refused as a real review refuses it, and the read reports why. */
    @Test
    void shouldReportACitationThatResolvesToNoElement() {
        var pending = pendingTrial();

        var receipt = admit(pending, unanchored());

        assertThat(receipt.withheldItems())
                .singleElement()
                .satisfies(withheld -> assertThat(withheld.reason())
                        .isEqualTo(CandidateRefusal.CITATION_ELEMENT_UNRESOLVED.wireValue()));
        var read = read(pending.review().getId());
        assertThat(read.withheldReason()).isEqualTo(CandidateRefusal.CITATION_ELEMENT_UNRESOLVED.wireValue());
        assertThat(read.outcome()).isNull();
        assertNothingReachedTheTeam(pending.review().getId());
    }

    private Map<String, String> trialOfBoard(String version) {
        return Map.of(
                "practiceSlug",
                scenario.practice().getSlug(),
                "itemId",
                board.getId().toString(),
                "itemVersion",
                version);
    }

    private WebTestClient.ResponseSpec start(Map<String, String> body) {
        return start(body, Objects.requireNonNull(scenario.account().getId()));
    }

    private WebTestClient.ResponseSpec start(Map<String, String> body, long account) {
        return http.post()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practice-trials")
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + account))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    private TrialDTO read(UUID id) {
        return Objects.requireNonNull(http.get()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practice-trials/" + id)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(TrialDTO.class)
                .returnResult()
                .getResponseBody());
    }

    /** A trial of the board's pinned version, as the request records it, with its job running attempt 1. */
    private ReviewAdmissionData.Pending pendingTrial() {
        var onBoard = new Scenario(scenario.workspace(), scenario.account(), scenario.practice(), board);
        var pending = admissions.pending(
                onBoard,
                submitted.versionId().toString(),
                ReviewOrigin.TRIAL,
                ReviewVersionKind.SUBMITTED_VERSION,
                ReviewAudience.OPERATIONAL,
                null);
        admissions.running(pending, 1);
        return pending;
    }

    /** One ended, priced model call of the trial's job in the usage ledger, under its run's current claim. */
    private void pricedCall(ReviewAdmissionData.Pending pending, String costUsd) {
        jdbc.update("""
                INSERT INTO llm_usage_event (id, workspace_id, run_id, lease_epoch, call_state, job_type, source_type,
                    source_id, source_attempt, review_id, model, model_kind, pricing_state, funding_source,
                    usage_provenance, cost_usd, started_at, occurred_at)
                SELECT gen_random_uuid(), j.workspace_id, j.run_id, r.lease_epoch, 'ENDED', 'PRACTICE_REVIEW',
                    'REVIEW_JOB', j.id, GREATEST(r.lease_epoch - 1, 0), j.review_id, 'test-model', 'CHAT', 'PRICED',
                    'INSTANCE', 'PROXY', ?, now(), now()
                FROM review_job j JOIN agent_run r ON r.id = j.run_id WHERE j.id = ?
                """, new BigDecimal(costUsd), pending.jobId());
    }

    private AdmissionReceipt admit(ReviewAdmissionData.Pending pending, EvidenceCitation citation) {
        long versionId =
                Objects.requireNonNull(scenario.practice().getCurrentVersion().getId());
        var candidate = new ResultCandidate(
                scenario.practice().getId(),
                versionId,
                board.getId(),
                submitted.versionId().toString(),
                null,
                ResultOutcome.NOT_MET,
                "The board leaves out where the cup goes back",
                "The board names the return but not where it happens.",
                new ResultEvidence(List.of(), null, null, List.of()),
                null,
                new HostCoverage(true, null, 1, 0, 0, List.of()),
                List.of(new ProblemCandidate(
                        0,
                        "return-place",
                        Severity.MAJOR,
                        "No return place",
                        "The sticky says to return the cup, not where.",
                        List.of(citation),
                        new StateBasis("The board has this problem."),
                        null)));
        return store.admit(
                pending.review().getWorkspaceId(), pending.review().getId(), pending.jobId(), 1, List.of(candidate));
    }

    private EvidenceCitation anchored() {
        return citation(new ElementAnchor(
                submitted.versionId().toString(), "main", "1:1", "sticky", "Return the cup at any counter"));
    }

    private EvidenceCitation unanchored() {
        return citation(null);
    }

    private static EvidenceCitation citation(@Nullable ElementAnchor anchor) {
        return new EvidenceCitation(
                ELEMENTS,
                "context/snapshot/main.txt",
                "context/snapshot/main.txt",
                null,
                null,
                1,
                1,
                "Return the cup at any counter",
                new CitationProof(CitationVerificationStatus.VERIFIED, "a".repeat(64), "b".repeat(64)),
                anchor);
    }

    /** No result, feedback, team feedback, thread post or work-place handoff for the trial. */
    private void assertNothingReachedTheTeam(UUID review) {
        assertThat(jdbc.queryForObject("""
                        SELECT (SELECT count(*) FROM result WHERE review_id = ?)
                          + (SELECT count(*) FROM feedback WHERE review_id = ?)
                          + (SELECT count(*) FROM team_feedback WHERE review_id = ?)
                          + (SELECT count(*) FROM team_thread WHERE review_id = ?)
                          + (SELECT count(*) FROM work_place_handoff WHERE review_id = ?)
                        """, Long.class, review, review, review, review, review))
                .isZero();
    }
}
