package de.tum.cit.aet.hephaestus.calibration.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.calibration.mcp.McpTrialFixtures;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialCitationDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialDTO;
import de.tum.cit.aet.hephaestus.mentor.adapter.privacy.PracticesPersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.web.MentoringCopy;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeTrialState;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeTrials;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import de.tum.cit.aet.hephaestus.practices.practice.dto.PracticeProposalDTO;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.StoredScripts;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.adapter.PracticesWorkspacePurgeAdapter;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.ReviewSourceNotReadyException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.review.CaseRetention;
import de.tum.cit.aet.hephaestus.reviews.review.ComparisonPlanDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ComparisonStartedDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTermination;
import de.tum.cit.aet.hephaestus.reviews.review.SavedCaseDTO;
import de.tum.cit.aet.hephaestus.reviews.review.SavedCases;
import de.tum.cit.aet.hephaestus.reviews.review.SavedTrialInputs;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReaders;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.admission.QuestionAnswer;
import de.tum.cit.aet.hephaestus.reviews.review.report.TrialReport;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.spi.StoppedPractices;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepFixtures;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepStatus;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.AdmittedReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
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
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamAiPermission;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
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

    private final LlmModelPrice price = new LlmModelPrice();

    @BeforeEach
    void setUp(@Autowired LlmModelPriceRepository prices) {
        databaseTestUtils.cleanDatabase();
        course = data.scenario(BOARD, DefinitionTestFixtures.teamBoard());
        // The dogfood loop tries a practice that reviews nothing yet.
        jdbc.update(
                "UPDATE practice SET state = 'DRAFT' WHERE id = ?",
                course.practice().getId());
        // A review plans only with a model bound to practice reviews; no run calls it.
        AdmittedReviewJobFixtures.snapshot(course.workspace(), connections, models, bindings, resolver, mapper);
        var binding = bindings.findByWorkspaceIdAndPurposeAndDataHandlingTier(
                        workspace(), ModelPurpose.PRACTICE_REVIEW, DataHandlingTier.UNDECLARED)
                .orElseThrow();
        price.setModel(Objects.requireNonNull(binding.getInstanceModel()));
        price.setPricingMode(PricingMode.NO_CHARGE);
        price.setNote("No charge for the test model.");
        price.setEffectiveFrom(Instant.now());
        prices.saveAndFlush(price);
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", workspace());
        team = team();
        student = member(team);
        join(team, requester());
    }

    @Autowired
    private CaseRetention caseRetention;

    @Autowired
    private OwnerScope ownerScope;

    @Autowired
    private EvidenceFolderPersonDataCatalog copies;

    @Test
    void shouldEraseTheCopyOfANamedPersonWithoutShowingItInTheirExport(
            @Autowired PracticesPersonDataCatalog practices) {
        var version = submit(student, team, null);
        var saved = saved(version);
        var unrelated = saved(version);
        var comparison = compared(comparing(saved), UUID.randomUUID());
        var trial = completed(read(firstReview(comparison)));
        owner.update("""
            UPDATE review_item SET detail=jsonb_build_object('developerId', CAST(? AS bigint))
            WHERE workspace_id=? AND review_id=?
            """, student, workspace(), trial);
        var identity = new PersonIdentity(888999, "named-person", null);
        var captured = saved.caseRef();
        assertThatThrownBy(() -> owner.update(
                        "UPDATE calibration_capture SET dependencies=dependencies-'identities' WHERE workspace_id=? AND id=?",
                        workspace(),
                        captured))
                .isInstanceOf(DataIntegrityViolationException.class);
        // The submitted board has no provider people of its own. Plant one role from a provider capture.
        owner.update("""
                UPDATE calibration_capture SET dependencies=dependencies || jsonb_build_object('roles', CAST(? AS jsonb),
                  'repositories',jsonb_build_array('not-a-number')) WHERE workspace_id=? AND id=?
                """, mapper.writeValueAsString(List.of(identity)), workspace(), captured);
        var scope = new PersonScope(student, List.of(identity), List.of());
        var store = copies.contributors().stream()
                .filter(c -> c.store().equals("calibration_capture"))
                .map(PersonDataCatalog.Store.class::cast)
                .findFirst()
                .orElseThrow();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            ownerScope.ofJob(requester());
            var mine = new PersonScope(requester(), List.of(), List.of());
            assertThat(store.export(store.select(mine), mine)).hasSize(2);
            assertThat(store.select(scope).rows()).hasSize(1);
        });
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            ownerScope.ofJob(student);
            var selection = store.select(scope);
            assertThat(selection.rows())
                    .anyMatch(row -> captured.toString().equals(row.columns().get("id")));
            assertThat(store.export(selection, scope)).isEmpty();
            var trials = practices.contributors().stream()
                    .filter(c -> c.store().equals("trial"))
                    .map(PersonDataCatalog.Store.class::cast)
                    .findFirst()
                    .orElseThrow();
            assertThat(trials.export(trials.select(scope), scope))
                    .singleElement()
                    .satisfies(row -> {
                        assertThat(row.path("id").asString()).isEqualTo(trial.toString());
                        assertThat(row.propertyNames())
                                .containsExactlyInAnyOrder(
                                        "id", "workspace_id", "status", "created_at", "completed_at");
                    });
            assertThat(jdbc.queryForList(
                            "SELECT id FROM calibration_capture WHERE workspace_id=? AND id=?",
                            UUID.class,
                            workspace(),
                            saved.caseRef()))
                    .isEmpty();
        });
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            ownerScope.ofJob(requester());
            assertThat(store.erase(store.select(scope), scope)).isOne();
        });
        assertNoCase(saved.caseRef());
        assertDetached(comparison);
        assertThat(listed(requester()).toString()).contains(unrelated.caseRef().toString());
        assertThat(owner.queryForList(
                        "SELECT id FROM calibration_file WHERE workspace_id=? AND capture_id=?",
                        UUID.class,
                        workspace(),
                        captured))
                .isEmpty();
    }

    @Test
    void shouldKeepACaseOutOfAnotherWorkspaceOfItsOwner() {
        var saved = saved(submit(student, team, null));
        var other = data.scenario(BOARD, DefinitionTestFixtures.teamBoard());
        memberships.createMembership(other.workspace(), requester(), WorkspaceRole.ADMIN);
        var path = "/workspaces/" + other.workspace().getWorkspaceSlug() + "/practice-trials/cases";
        http.get()
                .uri(path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(course)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content")
                .isEmpty();
        http.delete()
                .uri(path + "/" + saved.caseRef())
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(course)))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(listed(requester()).size()).isOne();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldExpireAtTheEarlierOfTheStoredDeadlineAndTheCurrentPolicy(boolean stored) {
        var first = saved(submit(student, team, null));
        var comparison = compared(comparing(first), UUID.randomUUID());
        owner.update(stored ? """
            UPDATE calibration_capture SET captured_at=now()-interval '2 hours',expires_at=now()-interval '1 minute'
            WHERE workspace_id=? AND account_id=?
            """ : """
            UPDATE calibration_capture SET captured_at=now()-interval '31 days',expires_at=now()+interval '1 day'
            WHERE workspace_id=? AND account_id=?
            """, workspace(), requester());
        assertThat(listed(requester()).size()).isZero();
        ScheduledLocks.free(jdbc, CaseRetention.class, "purge");
        caseRetention.purge();
        assertNoCase(first.caseRef());
        assertDetached(comparison);
    }

    @Test
    void shouldContinueToExpiredCasesAfterAnUnreadableCase() {
        saved(submit(student, team, null));
        saved(submit(student, team, null));
        saved(submit(student, team, null));
        var ids = owner.queryForList(
                "SELECT id FROM calibration_capture WHERE workspace_id=? AND account_id=? ORDER BY id",
                UUID.class,
                workspace(),
                requester());
        assertThat(ids).hasSize(3);
        owner.update("""
            UPDATE calibration_capture SET dependencies=jsonb_set(dependencies,'{repositories}','["broken"]')
            WHERE workspace_id=? AND id IN (?,?)
            """, workspace(), ids.getFirst(), ids.get(1));
        owner.update("""
            UPDATE calibration_capture SET captured_at=now()-interval '40 days' WHERE workspace_id=? AND id=?
            """, workspace(), ids.get(1));
        assertThat(listed(requester()).size()).isOne();
        ScheduledLocks.free(jdbc, CaseRetention.class, "purge");
        caseRetention.purge();
        assertThat(owner.queryForList(
                        "SELECT id FROM calibration_capture WHERE workspace_id=? AND account_id=?",
                        UUID.class,
                        workspace(),
                        requester()))
                .containsExactlyInAnyOrder(ids.getFirst(), ids.getLast());
    }

    @Test
    void shouldRemoveTheCaseWhenTheOwnerLosesTheAdminRole() {
        var first = saved(submit(student, team, null));
        assertThat(jdbc.update(
                        "UPDATE membership SET role='MEMBER' WHERE workspace_id=? AND account_id=?",
                        workspace(),
                        requester()))
                .isOne();
        ScheduledLocks.free(jdbc, CaseRetention.class, "purge");
        caseRetention.purge();
        assertNoCase(first.caseRef());
    }

    @Test
    void shouldStillDeleteAnUnreadableCaseButRefuseItsNote() {
        var kept = saved(submit(student, team, null));
        assertThat(owner.update("""
            UPDATE calibration_capture SET dependencies=jsonb_set(dependencies,'{repositories}','["broken"]')
            WHERE workspace_id=? AND account_id=?
            """, workspace(), requester())).isOne();
        String path = "/" + kept.caseRef();
        note(kept.caseRef(), "another note", requester())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        http.delete()
                .uri(cases() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(course)))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        assertNoCase(kept.caseRef());
        assertThat(owner.queryForList(
                        "SELECT id FROM calibration_capture WHERE workspace_id=? AND account_id=?",
                        UUID.class,
                        workspace(),
                        requester()))
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "UPDATE calibration_capture SET digest=repeat('0',64) WHERE workspace_id=? AND id=?",
                "UPDATE calibration_file SET content=content WHERE workspace_id=? AND capture_id=?",
            })
    void shouldForbidTheApplicationToChangeTheSavedWork(String change) {
        var first = saved(submit(student, team, null));
        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    ownerScope.ofJob(requester());
                    jdbc.update(change, workspace(), first.caseRef());
                }))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasStackTraceContaining("permission denied");
    }

    @Test
    void shouldContinueAfterDeletingTheLastCaseOfTheFirstPage() {
        var older = saved(submit(student, team, null));
        var newer = saved(submit(student, team, null));
        var token = ReviewIntegrationData.memberToken(course);
        var page = Objects.requireNonNull(http.get()
                .uri(cases() + "?size=1")
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
        assertThat(page.path("content").toString()).contains(newer.caseRef().toString());
        http.delete()
                .uri(cases() + "/" + newer.caseRef())
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        http.get()
                .uri(
                        cases() + "?size=1&cursor={cursor}",
                        page.path("nextCursor").asString())
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].caseRef")
                .isEqualTo(older.caseRef().toString());
    }

    private String comparisons() {
        return "/workspaces/" + course.workspace().getWorkspaceSlug() + "/practice-trials/comparisons";
    }

    private WebTestClient.ResponseSpec quote(UUID ref, List<String> versions, long account) {
        return http.post()
                .uri(comparisons() + "/plan")
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + account))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("caseRef", ref, "practiceVersionIds", versions))
                .exchange();
    }

    @Test
    void shouldRefuseAComparisonWithAnUnpricedModel(@Autowired LlmModelPriceRepository prices) {
        var saved = saved(submit(student, team, null));
        prices.delete(price);
        quote(saved.caseRef(), List.of(current()), requester())
                .expectStatus()
                .isEqualTo(503)
                .expectBody(Void.class);
    }

    @Test
    void shouldEstimateOnlyTheCapturedPracticeForItsOwnerWithoutStartingWork() {
        var saved = saved(submit(student, team, null));
        var version = current();
        var result = Objects.requireNonNull(quote(saved.caseRef(), List.of(version), requester())
                .expectStatus()
                .isOk()
                .expectBody(ComparisonPlanDTO.class)
                .returnResult()
                .getResponseBody());
        assertThat(result.versions()).singleElement().satisfies(planned -> {
            assertThat(planned.practiceVersionId()).isEqualTo(version);
            assertThat(planned.model()).isEqualTo("test-model");
        });
        assertThat(result.estimatedCost()).isNull();
        assertThat(result.toString()).doesNotContain("private-note");
        var other = admin();
        join(team, other);
        quote(saved.caseRef(), List.of(version), other)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        quote(saved.caseRef(), List.of(Long.toString(versionOfAnotherPractice())), requester())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review WHERE workspace_id=?", Long.class, workspace()))
                .isZero();
    }

    @Test
    void shouldRefusePlanningAndStartingInAnotherWorkspaceOfTheSameOwner() {
        var saved = saved(submit(student, team, null));
        var body = comparing(saved);
        var other = data.scenario(BOARD, DefinitionTestFixtures.teamBoard());
        memberships.createMembership(other.workspace(), requester(), WorkspaceRole.ADMIN);
        var path = "/workspaces/" + other.workspace().getWorkspaceSlug() + "/practice-trials/comparisons";
        var token = ReviewIntegrationData.memberToken(course);
        var localVersion = Objects.requireNonNull(
                        other.practice().getCurrentVersion().getId())
                .toString();
        http.post()
                .uri(path + "/plan")
                .headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(comparing(saved, List.of(localVersion)))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        var key = UUID.randomUUID();
        http.post()
                .uri(path)
                .header("Idempotency-Key", key.toString())
                .headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(compared(body, key).reviewIds()).hasSize(1);
    }

    @Test
    void shouldRefuseAnInvalidChoiceOfVersions() {
        var ref = UUID.randomUUID();
        for (var chosen : List.of(
                List.<String>of(),
                List.of("bad"),
                List.of("9999999999999999999"),
                List.of("1", "1"),
                List.of("1", "2", "3"))) {
            quote(ref, chosen, requester()).expectStatus().isBadRequest().expectBody(Void.class);
        }
    }

    @Autowired
    private SavedTrialInputs inputs;

    @Autowired
    private PersonDataCopyRecorder recorder;

    private String current() {
        return Objects.requireNonNull(course.practice().getCurrentVersion().getId())
                .toString();
    }

    private String another() {
        return Objects.requireNonNull(versions.append(
                                course.practice(),
                                DefinitionTestFixtures.withCriteria(
                                        DefinitionTestFixtures.teamBoard(), "Show each step."),
                                requester())
                        .getId())
                .toString();
    }

    private Map<String, Object> comparing(SavedCaseDTO saved) {
        return comparing(saved, List.of(current()));
    }

    private static Map<String, Object> comparing(SavedCaseDTO saved, List<String> versions) {
        return Map.of("caseRef", saved.caseRef(), "practiceVersionIds", versions);
    }

    private WebTestClient.ResponseSpec compare(Map<String, Object> body, UUID key, long account) {
        return http.post()
                .uri(comparisons())
                .header("Idempotency-Key", key.toString())
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + account))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    private ComparisonStartedDTO compared(Map<String, Object> body, UUID key) {
        return Objects.requireNonNull(compare(body, key, requester())
                .expectStatus()
                .isAccepted()
                .expectBody(ComparisonStartedDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec activeComparisons(long reader) {
        return http.get()
                .uri(comparisons() + "/active")
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + reader))
                .exchange();
    }

    private WebTestClient.ResponseSpec report(UUID id, long reader) {
        return http.get()
                .uri(comparisons() + "/" + id)
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + reader))
                .exchange();
    }

    private static UUID firstReview(ComparisonStartedDTO comparison) {
        return comparison.reviewIds().getFirst();
    }

    @Test
    void shouldQueueOneTestForEachVersionOnTheSameBytesAndKeepTheNoteOutOfEveryRun() {
        var submitted = submit(student, team, null);
        var saved = saved(submitted);
        var chosen = List.of(current(), another());
        var body = comparing(saved, chosen);
        var key = UUID.randomUUID();
        var started = compared(body, key);
        assertThat(started.reviewIds()).hasSize(2).doesNotHaveDuplicates();
        http.get()
                .uri("/workspaces/" + course.workspace().getWorkspaceSlug() + "/overview/mentoring?allTime=true")
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + requester()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.calibration.practices")
                .isEqualTo(1)
                .jsonPath("$.calibration.versions")
                .isEqualTo(2)
                .jsonPath("$.testDays[0].queued")
                .isEqualTo(2)
                .jsonPath("$.calibration.queued")
                .isEqualTo(2)
                .jsonPath("$.calibration.savedCases")
                .isEqualTo(1)
                .jsonPath("$.calibration.comparisons")
                .isEqualTo(1)
                .jsonPath("$.testDays[0].amount")
                .isEqualTo(2)
                .jsonPath("$.testDays[0].failed")
                .isEqualTo(0)
                .jsonPath("$.calibration.caseId")
                .doesNotExist();
        activeComparisons(requester())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.length()")
                .isEqualTo(1)
                .jsonPath("$[0].comparisonId")
                .isEqualTo(started.comparisonId().toString())
                .jsonPath("$[0].running")
                .isEqualTo(false);
        activeComparisons(student).expectStatus().isForbidden().expectBody(Void.class);
        assertThat(compared(body, key)).isEqualTo(started);
        compare(comparing(saved), key, requester())
                .expectStatus()
                .isEqualTo(422)
                .expectBody(String.class)
                .value(refusal -> assertThat(refusal).contains("trial.refused.request-conflict"));
        compare(comparing(saved, chosen.reversed()), key, requester())
                .expectStatus()
                .isEqualTo(422)
                .expectBody(String.class)
                .value(refusal -> assertThat(refusal).contains("trial.refused.request-conflict"));
        note(saved.caseRef(), "later-note", requester()).expectStatus().isOk().expectBody(Void.class);
        submit(student, team, submitted.itemId());
        var expectedFiles = new HashMap<String, String>();
        for (int i = 0; i < 2; i++) {
            var review = started.reviewIds().get(i);
            var trial = read(review);
            assertThat(trial.status()).isEqualTo(ReviewStatus.QUEUED);
            assertThat(trial.itemVersion()).isEqualTo(submitted.versionId().toString());
            assertThat(trial.practiceVersionId()).isEqualTo(chosen.get(i));
            try (var copied = recorder.begin()) {
                var prepared = inputs.prepare(workspace(), review);
                assertThat(copied.copiedJobIds()).isEmpty();
                assertThat(prepared.record().toString()).doesNotContain("private-note", "later-note");
                try (var evidence = prepared.evidence()) {
                    var files = new HashMap<String, String>();
                    evidence.files()
                            .forEach((path, bytes) -> files.put(path, new String(bytes, StandardCharsets.UTF_8)));
                    assertThat(files.toString()).contains(QUOTE).doesNotContain("private-note", "later-note");
                    if (i == 0) expectedFiles.putAll(files);
                    else assertThat(files).isEqualTo(expectedFiles);
                }
            }
        }
        completed(read(started.reviewIds().getLast()));
        report(started.comparisonId(), requester())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.saved.note")
                .isEqualTo("later-note")
                .jsonPath("$.tests.length()")
                .isEqualTo(2)
                .jsonPath("$.tests[0].practiceVersionId")
                .isEqualTo(chosen.getFirst())
                .jsonPath("$.tests[0].state")
                .isEqualTo("queued")
                .jsonPath("$.tests[1].practiceVersionId")
                .isEqualTo(chosen.getLast())
                .jsonPath("$.tests[1].outcome.outcome")
                .isEqualTo("NOT_MET");
        completed(read(firstReview(started)));
        assertThat(owner.queryForObject("""
            SELECT count(*) FROM review r WHERE r.workspace_id=? AND r.saved_case_id=? AND r.kind='TRIAL'
              AND r.origin='TRIAL' AND r.checks->>'savedTrial'='true' AND r.status='COMPLETE'
              AND NOT EXISTS (SELECT 1 FROM result WHERE review_id=r.id)
              AND NOT EXISTS (SELECT 1 FROM feedback WHERE review_id=r.id)
              AND NOT EXISTS (SELECT 1 FROM review_feedback WHERE review_id=r.id)
              AND NOT EXISTS (SELECT 1 FROM mentor_event WHERE review_id=r.id)
            """, Long.class, workspace(), saved.caseRef()))
                .isEqualTo(2L);
    }

    @Test
    void shouldStartNoTestWhenOneVersionIsRefused() {
        var saved = saved(submit(student, team, null));
        var body = comparing(saved, List.of(current(), Long.toString(versionOfAnotherPractice())));
        compare(body, UUID.randomUUID(), requester())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review WHERE workspace_id=?", Long.class, workspace()))
                .isZero();
    }

    private WebTestClient.ResponseSpec cancelComparisonTrial(UUID id, long account) {
        return http.post()
                .uri("/workspaces/" + course.workspace().getWorkspaceSlug() + "/practices/reviews/" + id + "/cancel")
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + account))
                .exchange();
    }

    @Test
    void shouldCancelOnlyTheTestThatItsOwnerNames() {
        var saved = saved(submit(student, team, null));
        var started = compared(comparing(saved, List.of(current(), another())), UUID.randomUUID());
        var first = firstReview(started);
        var second = started.reviewIds().getLast();
        long other = admin();
        join(team, other);
        cancelComparisonTrial(first, other).expectStatus().isNotFound().expectBody(Void.class);
        assertThat(cancelRequested(first)).isFalse();
        cancelComparisonTrial(first, requester())
                .expectStatus()
                .isNoContent()
                .expectBody()
                .isEmpty();
        assertThat(cancelRequested(first)).isTrue();
        assertThat(cancelRequested(second)).isFalse();
        completed(read(second));
        cancelComparisonTrial(second, requester())
                .expectStatus()
                .isNoContent()
                .expectBody()
                .isEmpty();
        assertThat(cancelRequested(second)).isFalse();
        report(started.comparisonId(), requester())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.tests[1].outcome.outcome")
                .isEqualTo("NOT_MET");
    }

    private boolean cancelRequested(UUID review) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT cancel_requested FROM review WHERE workspace_id=? AND id=?",
                Boolean.class,
                workspace(),
                review));
    }

    @Test
    void shouldNotFindTheComparisonWhenTheDraftAndItsTrialsAreDeleted() {
        var saved = saved(submit(student, team, null));
        var comparison = withOneEndedAndOneOpenTrial(saved);
        var drafts = "/workspaces/" + course.workspace().getWorkspaceSlug() + "/practice-drafts/";
        var token = ReviewIntegrationData.memberToken(course);
        var proposals = Objects.requireNonNull(http.get()
                .uri(drafts + "proposals")
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(PracticeProposalDTO.class)
                .returnResult()
                .getResponseBody());
        var tag = proposals.stream()
                .filter(proposal -> proposal.slug().equals(course.practice().getSlug()))
                .findFirst()
                .orElseThrow()
                .etag();
        http.delete()
                .uri(drafts + course.practice().getSlug())
                .headers(h -> h.setBearerAuth(token))
                .header("If-Match", tag)
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        report(comparison.comparisonId(), requester())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(listed(requester()).size()).isOne();
    }

    @Test
    void shouldRefuseAnotherAdminOrWorkspaceAndStopWhenAccessEnds() {
        var saved = saved(submit(student, team, null));
        var body = comparing(saved);
        var key = UUID.randomUUID();
        var started = compared(body, key);
        var id = started.comparisonId();
        long other = admin();
        join(team, other);
        compare(body, key, other).expectStatus().isNotFound().expectBody(Void.class);
        report(id, other).expectStatus().isNotFound().expectBody(Void.class);
        activeComparisons(other)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[0].comparisonId")
                .isEqualTo(id.toString())
                .jsonPath("$[0].tests[0].state")
                .isEqualTo("QUEUED")
                .jsonPath("$[0].tests[0].reviewId")
                .doesNotExist()
                .jsonPath("$[0].caseId")
                .doesNotExist();
        var another = data.scenario(BOARD, DefinitionTestFixtures.teamBoard());
        memberships.createMembership(another.workspace(), requester(), WorkspaceRole.ADMIN);
        http.get()
                .uri("/workspaces/" + another.workspace().getWorkspaceSlug() + "/practice-trials/comparisons/" + id)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(course)))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        for (long[] pair : List.of(
                new long[] {workspace(), other}, new long[] {another.workspace().getId(), requester()})) {
            assertThatThrownBy(() -> owner.update(
                            "UPDATE review SET workspace_id=?,requested_by_id=? WHERE workspace_id=? AND id=?",
                            pair[0],
                            pair[1],
                            workspace(),
                            firstReview(started)))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        UUID trial = completed(read(firstReview(started)));
        leave();
        report(id, requester()).expectStatus().isNotFound().expectBody(Void.class);
        activeComparisons(requester())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.length()")
                .isEqualTo(0);
        assertThat(compared(body, key)).isEqualTo(started);
        compare(body, UUID.randomUUID(), requester())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        readTrial(trial, ReviewIntegrationData.memberToken(course))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(inputs.available(workspace(), trial)).isFalse();
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM review WHERE workspace_id=? AND saved_case_id=?",
                        Long.class,
                        workspace(),
                        saved.caseRef()))
                .isOne();
    }

    private ComparisonStartedDTO withOneEndedAndOneOpenTrial(SavedCaseDTO saved) {
        var started = compared(comparing(saved, List.of(current(), another())), UUID.randomUUID());
        completed(read(firstReview(started)));
        return started;
    }

    @Test
    void shouldClearTheLinksOfOpenAndEndedTrialsWhenTheRequesterDeletesTheCase() {
        var saved = saved(submit(student, team, null));
        var started = withOneEndedAndOneOpenTrial(saved);
        http.delete()
                .uri(cases() + "/" + saved.caseRef())
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(course)))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        assertBothDetachedWithReport(started);
    }

    private void assertBothDetachedWithReport(ComparisonStartedDTO started) {
        assertDetached(started);
        assertThat(owner.queryForList(
                        """
                SELECT report IS NOT NULL FROM review WHERE workspace_id=? AND id IN (?,?)
                AND saved_case_id IS NULL ORDER BY (id=?) DESC
                """,
                        Boolean.class,
                        workspace(),
                        firstReview(started),
                        started.reviewIds().getLast(),
                        firstReview(started)))
                .containsExactly(true, false);
    }

    private void assertDetached(ComparisonStartedDTO started) {
        report(started.comparisonId(), requester()).expectStatus().isNotFound().expectBody(Void.class);
        var trial = firstReview(started);
        assertThat(owner.queryForMap(
                        "SELECT saved_case_id, checks->>'savedTrial' AS saved FROM review WHERE workspace_id=? AND id=?",
                        workspace(),
                        trial))
                .containsEntry("saved_case_id", null)
                .containsEntry("saved", "true");
        assertThat(inputs.saved(workspace(), trial)).isTrue();
        assertThat(inputs.available(workspace(), trial)).isFalse();
        assertThatThrownBy(() -> inputs.check(workspace(), trial))
                .as("a later attempt gets no copy")
                .isInstanceOf(JobPreparationException.class)
                .isNotInstanceOf(ReviewSourceNotReadyException.class);
    }

    @Test
    void shouldShowSavedTrialStepsOnlyToTheOwnerWhileTheCaseIsAvailable(@Autowired List<McpTool> tools) {
        var saved = saved(submit(student, team, null));
        var comparison = compared(comparing(saved), UUID.randomUUID());
        var trial = firstReview(comparison);
        var job = data.job(
                workspace(),
                new ReviewAssignmentId(
                        trial,
                        course.practice().getId(),
                        Long.parseLong(read(trial).itemId())));
        var step = ReviewStepFixtures.store(workspace(), job, "read", ReviewStepStatus.SUCCEEDED, null);
        long other = admin();
        join(team, other);
        var calls = new TrialToolCalls(tools, mapper);
        assertStepAccess(calls, trial, step, requester(), true);
        assertStepAccess(calls, trial, step, other, false);
        owner.update(
                "UPDATE calibration_capture SET captured_at=now()-interval '2 hours',expires_at=now()-interval '1 minute' WHERE workspace_id=? AND account_id=?",
                workspace(),
                requester());
        assertStepAccess(calls, trial, step, requester(), false);
    }

    private void assertStepAccess(TrialToolCalls calls, UUID trial, UUID step, long account, boolean allowed) {
        String list = "/workspaces/" + course.workspace().getWorkspaceSlug() + "/practices/reviews/" + trial + "/steps";
        for (String path : List.of(list, list + "/" + step)) {
            var response = http.get()
                    .uri(path)
                    .headers(h -> h.setBearerAuth("mock-jwt-member-" + account))
                    .exchange();
            if (allowed)
                response.expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath(path.equals(list) ? "$.steps[0].id" : "$.step.id")
                        .isEqualTo(step.toString());
            else response.expectStatus().isNotFound().expectBody(Void.class);
        }
        try {
            TrialToolCalls.asAdmin(course, account);
            Map<String, Object> all = Map.of("reviewId", trial.toString());
            Map<String, Object> one = Map.of("reviewId", trial.toString(), "stepId", step.toString());
            if (allowed) {
                assertThat(calls.call("list_review_steps", all)
                                .path("steps")
                                .path(0)
                                .path("id")
                                .asString())
                        .isEqualTo(step.toString());
                assertThat(calls.call("get_review_step", one)
                                .path("step")
                                .path("id")
                                .asString())
                        .isEqualTo(step.toString());
            } else {
                assertThatThrownBy(() -> calls.call("list_review_steps", all))
                        .isInstanceOf(EntityNotFoundException.class);
                assertThatThrownBy(() -> calls.call("get_review_step", one))
                        .isInstanceOf(EntityNotFoundException.class);
            }
        } finally {
            TrialToolCalls.clear();
        }
    }

    @Test
    void shouldKeepSavedTrialsOutOfReviewHistoryEvenAfterDetachment(
            @Autowired List<McpTool> tools, @Autowired ReviewRepository reviews) {
        var saved = saved(submit(student, team, null));
        var comparison = compared(comparing(saved), UUID.randomUUID());
        var trial = firstReview(comparison);
        assertThat(reviews.findActiveIds(workspace())).contains(trial);
        assertThat(reviews.findReadableActiveIds(workspace(), TeamReaders.parameter(Set.of(team)), requester()))
                .doesNotContain(trial);
        completed(read(trial));
        var calls = new TrialToolCalls(tools, mapper);
        long other = admin();
        join(team, other);
        assertTrialHidden(trial, other, calls);
        readTrial(trial, ReviewIntegrationData.memberToken(course))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        owner.update("""
            UPDATE calibration_capture SET captured_at=now()-interval '2 hours',expires_at=now()-interval '1 minute'
            WHERE workspace_id=? AND account_id=?
            """, workspace(), requester());
        assertTrialHidden(trial, requester(), calls);
        ScheduledLocks.free(jdbc, CaseRetention.class, "purge");
        caseRetention.purge();
        assertDetached(comparison);
        assertTrialHidden(trial, requester(), calls);
        long version =
                Objects.requireNonNull(course.practice().getCurrentVersion().getId());
        var tried = Objects.requireNonNull(
                practiceTrials.tried(workspace(), Set.of(version), requester()).get(version));
        assertThat(tried.state()).isEqualTo(PracticeTrialState.ANSWERED);
        assertThat(tried.ownTrialId()).isNull();
    }

    private void assertTrialHidden(UUID trial, long account, TrialToolCalls calls) {
        var token = "mock-jwt-member-" + account;
        readTrial(trial, token).expectStatus().isNotFound().expectBody(Void.class);
        try {
            TrialToolCalls.asAdmin(course, account);
            assertThat(calls.listed(Map.of("kind", "TRIAL"))).doesNotContain(trial.toString());
            assertThatThrownBy(() -> calls.call("get_review", Map.of("reviewId", trial.toString())))
                    .isInstanceOf(EntityNotFoundException.class);
        } finally {
            TrialToolCalls.clear();
        }
        String reviews = "/workspaces/" + course.workspace().getWorkspaceSlug() + "/practices/reviews";
        http.get()
                .uri(reviews + "?reviewId=" + trial)
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content")
                .isEmpty()
                .jsonPath("$.totalElements")
                .isEqualTo(0);
        for (String path : List.of(
                "/" + trial,
                "/" + trial + "/coverage",
                "/" + trial + "/feedback-checks",
                "/" + trial + "/trace",
                "/lineage?kind=REVIEW&reviewId=" + trial)) {
            http.get()
                    .uri(reviews + path)
                    .headers(h -> h.setBearerAuth(token))
                    .exchange()
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }
    }

    @Test
    void shouldPurgeComparisonsWithTheWorkspace(@Autowired PracticesWorkspacePurgeAdapter purge) {
        var saved = saved(submit(student, team, null));
        compared(comparing(saved), UUID.randomUUID());
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> purge.deleteWorkspaceData(workspace()));
        assertNoCase(saved.caseRef());
        assertThat(owner.queryForList("SELECT id FROM review WHERE workspace_id=?", UUID.class, workspace()))
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldDetachTrialsEvenIfErasureClearsTheRequesterFirst(
            boolean clearFirst, @Autowired PracticesPersonDataCatalog practices) {
        var saved = saved(submit(student, team, null));
        var started = withOneEndedAndOneOpenTrial(saved);
        var scope = new PersonScope(requester(), List.of(), List.of());
        var captures = copies.contributors().stream()
                .filter(c -> c.store().equals("calibration_capture"))
                .map(PersonDataCatalog.Store.class::cast)
                .findFirst()
                .orElseThrow();
        var reviews = practices.contributors().stream()
                .filter(c -> c.store().equals("review"))
                .map(PersonDataCatalog.Store.class::cast)
                .findFirst()
                .orElseThrow();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            ownerScope.ofJob(requester());
            var trialRows = reviews.select(scope);
            var caseRows = captures.select(scope);
            if (clearFirst) reviews.erase(trialRows, scope);
            assertThat(captures.erase(caseRows, scope)).isOne();
            if (!clearFirst) reviews.erase(trialRows, scope);
            assertThat(jdbc.queryForObject(
                            """
                    SELECT count(*) FROM review WHERE workspace_id=? AND id IN (?,?)
                      AND saved_case_id IS NULL AND requested_by_id IS NULL
                    """,
                            Long.class,
                            workspace(),
                            firstReview(started),
                            started.reviewIds().getLast()))
                    .isEqualTo(2L);
        });
        assertBothDetachedWithReport(started);
    }

    @Test
    void shouldTakeTheTrialLockBeforeDeletingItsCaptureWhileTheTrialEnds(@Autowired SavedCases cases) throws Exception {
        var saved = saved(submit(student, team, null));
        var comparison = compared(comparing(saved), UUID.randomUUID());
        var trial = read(firstReview(comparison));
        var ending = HeldTransaction.holdIn(new TransactionTemplate(transactionManager), jdbc, () -> completed(trial));
        var deleting = CompletableFuture.runAsync(
                () -> cases.delete(PersonActFixture.self(requester()), workspace(), saved.caseRef()),
                Thread::startVirtualThread);
        ending.commitAfter(
                deleting,
                () -> assertThat(ending.blockedStatements()).anyMatch(sql -> sql.contains("FOR UPDATE OF r")));
        deleting.get(30, TimeUnit.SECONDS);
        assertDetached(comparison);
        assertThat(owner.queryForObject(
                        "SELECT report IS NOT NULL FROM review WHERE workspace_id=? AND id=?",
                        Boolean.class,
                        workspace(),
                        trial.id()))
                .isTrue();
    }

    @Test
    void shouldSkipRetentionWhileAccountErasureHoldsTheCopyFence(@Autowired PersonDataCopyFence fence)
            throws Exception {
        var saved = saved(submit(student, team, null));
        var comparison = compared(comparing(saved), UUID.randomUUID());
        owner.update("""
            UPDATE calibration_capture SET captured_at=now()-interval '2 hours',expires_at=now()-interval '1 minute'
            WHERE workspace_id=? AND account_id=?
            """, workspace(), requester());
        var captures = copies.contributors().stream()
                .filter(c -> c.store().equals("calibration_capture"))
                .map(PersonDataCatalog.Store.class::cast)
                .findFirst()
                .orElseThrow();
        var scope = new PersonScope(requester(), List.of(), List.of());
        var erasing =
                HeldTransaction.holdIn(new TransactionTemplate(transactionManager), jdbc, fence::holdForErasure, () -> {
                    ownerScope.ofJob(requester());
                    assertThat(captures.erase(captures.select(scope), scope)).isOne();
                });
        ScheduledLocks.free(jdbc, CaseRetention.class, "purge");
        var sweep = CompletableFuture.runAsync(caseRetention::purge, Thread::startVirtualThread);
        erasing.commitAfter(sweep, () -> assertThat(sweep).isDone());
        sweep.get(30, TimeUnit.SECONDS);
        assertDetached(comparison);
    }

    @Test
    void shouldSerializeOwnerDeletionWithWorkspacePurge(
            @Autowired SavedCases cases, @Autowired PracticesWorkspacePurgeAdapter purge) throws Exception {
        var saved = saved(submit(student, team, null));
        compared(comparing(saved), UUID.randomUUID());
        var tx = new TransactionTemplate(transactionManager);
        var deleting = HeldTransaction.holdIn(
                tx, jdbc, () -> cases.delete(PersonActFixture.self(requester()), workspace(), saved.caseRef()));
        var purging = CompletableFuture.runAsync(
                () -> tx.executeWithoutResult(status -> {
                    jdbc.queryForObject("SELECT id FROM workspace WHERE id=? FOR UPDATE", Long.class, workspace());
                    purge.deleteWorkspaceData(workspace());
                }),
                Thread::startVirtualThread);
        deleting.commitAfter(purging, () -> assertThat(purging).isNotDone());
        purging.get(30, TimeUnit.SECONDS);
        assertNoCase(saved.caseRef());
        assertThat(owner.queryForList("SELECT id FROM review WHERE workspace_id=?", UUID.class, workspace()))
                .isEmpty();
    }

    private String cases() {
        return "/workspaces/" + course.workspace().getWorkspaceSlug() + "/practice-trials/cases";
    }

    private WebTestClient.ResponseSpec casePost(String path, Object body, long adminId) {
        return http.post()
                .uri(cases() + path)
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + adminId))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    private WebTestClient.ResponseSpec note(UUID caseRef, String text, long account) {
        return http.put()
                .uri(cases() + "/" + caseRef + "/note")
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + account))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("note", text))
                .exchange();
    }

    private SavedCaseDTO saved(Submitted version) {
        return Objects.requireNonNull(casePost(
                        "",
                        Map.of("trial", trialOf(board(version), version.versionId()), "note", "private-note"),
                        requester())
                .expectStatus()
                .isCreated()
                .expectBody(SavedCaseDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private JsonNode listed(long reader) {
        return Objects.requireNonNull(http.get()
                        .uri(cases())
                        .headers(h -> h.setBearerAuth("mock-jwt-member-" + reader))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(JsonNode.class)
                        .returnResult()
                        .getResponseBody())
                .path("content");
    }

    private void assertNoCase(UUID id) {
        assertThat(owner.queryForList(
                        "SELECT id FROM calibration_capture WHERE workspace_id=? AND id=?",
                        UUID.class,
                        workspace(),
                        id))
                .isEmpty();
    }

    @Test
    void shouldRefuseInvalidNotesAndRemoveOne() {
        var version = submit(student, team, null);
        var trial = trialOf(board(version), version.versionId());
        casePost("", Map.of("note", "missing work"), requester())
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        for (var text : List.of("x".repeat(4001), "bad\0text"))
            casePost("", Map.of("trial", trial, "note", text), requester())
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(Void.class);
        assertThat(listed(requester()).size()).isZero();
        var original = saved(version);
        assertThat(original.noteEditedAt()).isNotNull();
        for (var text : List.of("x".repeat(4001), "bad\0text"))
            note(original.caseRef(), text, requester())
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(Void.class);
        var cleared = Objects.requireNonNull(note(original.caseRef(), "", requester())
                .expectStatus()
                .isOk()
                .expectBody(SavedCaseDTO.class)
                .returnResult()
                .getResponseBody());
        assertThat(cleared.note()).isNull();
        assertThat(cleared.caseRef()).isEqualTo(original.caseRef());
        assertThat(listed(requester()).toString()).doesNotContain("private-note");
    }

    @Test
    void shouldLetOnlyTheOwnerReadEditAndDeleteTheCaseAndStartNoReview() {
        var version = submit(student, team, null);
        var first = saved(version);
        var other = admin();
        join(team, other);
        assertThat(listed(other).size()).isZero();
        note(first.caseRef(), "guess", other).expectStatus().isNotFound().expectBody(Void.class);
        var edited = Objects.requireNonNull(note(first.caseRef(), "another-note", requester())
                .expectStatus()
                .isOk()
                .expectBody(SavedCaseDTO.class)
                .returnResult()
                .getResponseBody());
        assertThat(edited.caseRef()).isEqualTo(first.caseRef());
        assertThat(edited.expiresAt()).isEqualTo(first.expiresAt());
        assertThat(edited.noteEditedAt()).isAfter(first.noteEditedAt());
        assertThat(listed(requester()).toString()).contains("another-note").doesNotContain("private-note");
        assertThat(owner.queryForObject(
                        "SELECT CAST(dependencies->>'practiceId' AS bigint) FROM calibration_capture WHERE workspace_id=? AND id=?",
                        Long.class,
                        workspace(),
                        first.caseRef()))
                .isEqualTo(course.practice().getId());
        var files = owner.queryForList(
                "SELECT convert_from(content,'UTF8') FROM calibration_file WHERE workspace_id=? AND capture_id=?",
                String.class,
                workspace(),
                first.caseRef());
        assertThat(files.toString()).contains(QUOTE).doesNotContain("private-note", "another-note");
        assertThat(jdbc.queryForList("SELECT id FROM review WHERE workspace_id=?", UUID.class, workspace()))
                .isEmpty();
        http.delete()
                .uri(cases() + "/" + first.caseRef())
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + other))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        http.delete()
                .uri(cases() + "/" + first.caseRef())
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(course)))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        assertNoCase(first.caseRef());
        assertThat(owner.queryForList(
                        "SELECT id FROM calibration_file WHERE workspace_id=? AND capture_id=?",
                        UUID.class,
                        workspace(),
                        first.caseRef()))
                .isEmpty();
    }

    @Test
    void shouldRefuseAWithdrawnVersionBeforeTheSweepAndThenEraseItsCase() {
        var version = submit(student, team, null);
        var first = saved(version);
        var other = saved(submit(student, team, version.itemId()));
        var comparison = compared(comparing(first), UUID.randomUUID());
        withdraw(version);
        assertThat(listed(requester()).toString())
                .doesNotContain(first.caseRef().toString())
                .contains(other.caseRef().toString());
        note(first.caseRef(), "gone", requester()).expectStatus().isNotFound().expectBody(Void.class);
        ScheduledLocks.free(jdbc, CaseRetention.class, "purge");
        caseRetention.purge();
        assertNoCase(first.caseRef());
        assertDetached(comparison);
        assertThat(listed(requester()).size()).isOne();
    }

    @Test
    void shouldRefuseToSaveWhenTeamAccessEndsDuringCapture() throws Exception {
        var version = submit(student, team, null);
        var body = Map.of("trial", trialOf(board(version), version.versionId()));
        var losing = HeldTransaction.holdIn(new TransactionTemplate(transactionManager), jdbc, () -> {
            jdbc.queryForObject("SELECT id FROM workspace WHERE id=? FOR UPDATE", Long.class, workspace());
            leave();
        });
        var pending = CompletableFuture.supplyAsync(() -> casePost("", body, requester()), Thread::startVirtualThread);
        losing.commitAfter(pending, () -> assertThat(pending).isNotDone());
        pending.get(30, TimeUnit.SECONDS).expectStatus().isEqualTo(409).expectBody(Void.class);
        assertThat(owner.queryForList(
                        "SELECT id FROM calibration_capture WHERE workspace_id=? AND account_id=?",
                        UUID.class,
                        workspace(),
                        requester()))
                .isEmpty();
    }

    @Test
    void shouldLoseTheSavedCaseWithTeamAccess() {
        var first = saved(submit(student, team, null));
        leave();
        assertThat(listed(requester()).size()).isZero();
        ScheduledLocks.free(jdbc, CaseRetention.class, "purge");
        caseRetention.purge();
        assertNoCase(first.caseRef());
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

    @Test
    void shouldRefuseATrialOfAVersionWithAScript() {
        var first = submit(student, team, null);
        StoredScripts.store(
                jdbc,
                new TransactionTemplate(transactionManager),
                workspace(),
                Objects.requireNonNull(course.practice().getCurrentVersion().getId()),
                "export default {};");

        refused(trialOf(board(first), null), "trial.refused.cannot-run");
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
