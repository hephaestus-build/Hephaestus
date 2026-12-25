package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunsFixtures;
import de.tum.cit.aet.hephaestus.delivery.spi.ReviewCommandReplies;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackGate;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.tenancy.TenancyViolations;
import de.tum.cit.aet.hephaestus.practices.AppliesWhen;
import de.tum.cit.aet.hephaestus.practices.AppliesWhenClause;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.PracticeReads;
import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.PracticeService;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeState;
import de.tum.cit.aet.hephaestus.practices.spi.ReadNeed;
import de.tum.cit.aet.hephaestus.reviews.events.BotCommandReceivedEvent;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFreshness;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.result.TeamObservationReads;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewRequestedDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStartCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewFreshness;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.testconfig.EarlyApplication;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.OwnSpy;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestChecksRecord;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.review.setup.TeamReviewSetupDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackMode;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicReference;
import org.awaitility.core.ConditionTimeoutException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * One review of a real pull request, from its request to its admitted results and the run that composes them, with only the container and the
 * model's judgement stubbed. The server requests the review's sandbox; the sandbox ({@link ReviewSandboxStub}) pulls its
 * run, which captures the work, and speaks the runner's protocol over the gateway with its own token; the review model
 * is a stub provider behind the real proxy. Between the capture and the first practice start the work may change, as it does on a live install.
 * A review whose readiness withholds every practice spends no attempt on it and shows no failed job.
 */
// The agent runtime without a cluster. Every class with these three annotations shares one application, and the lock on
// the replaced client keeps such classes apart, so one class at a time has the sandbox and the model provider.
@MockitoBean(name = "sandboxKubernetesClient", types = KubernetesClient.class, enforceOverride = true)
@Import({AgentRuntimeTestSupport.class, AgentRuntimeTestSupport.Sandbox.class})
@ContextConfiguration(initializers = AgentRuntimeTestSupport.Settings.class, loader = EarlyApplication.class)
@ResourceLock(value = LlmCatalogTestFixtures.INSTANCE_SETTINGS, mode = ResourceAccessMode.READ)
class ReviewEndToEndIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final ItemKind TEAM_BOARD = new ItemKind("team.board");

    /** The slug of a practice in each workspace: a slug names a practice within its workspace only. */
    private static final String PRACTICE_SLUG = "states-its-change";

    /** What happens to the work between its capture and the first practice start. */
    enum Between {
        NOTHING,
        /** A new head replaces the version that the occasion recorded. */
        A_COMMIT_IS_PUSHED
    }

    /** What the practice reads: the work and its discussion, or sources that leave the work record out. */
    enum Reads {
        THE_WORK,
        /** The same sources, saved before the current source contract. */
        THE_WORK_ON_CONTRACT_3_0_0,
        NOT_THE_RECORD
    }

    /** How the review was asked for: by a person, or by a provider event whose occasion the review then reads. */
    enum Asked {
        BY_REQUEST,
        BY_EVENT
    }

    @Autowired
    private ReviewSandboxStub sandbox;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private AgentRuntimeTestSupport runtime;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private PullRequestRepository pulls;

    @Autowired
    private ItemIndexService itemWriter;

    @Autowired
    private List<ItemSource> itemSources;

    @Autowired
    private PracticeVersionService practiceVersions;

    @Autowired
    private PracticeRepository practices;

    @Autowired
    private PracticeService practiceService;

    @Autowired
    private ReviewService reviews;

    @Autowired
    private ReviewRequestPolicy requestPolicy;

    @Autowired
    private ReviewRequestService requests;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserRepository users;

    @Autowired
    private ResultFreshness freshness;

    @Autowired
    private ResultRepository results;

    @Autowired
    private FeedbackGate feedbackGate;

    @Autowired
    private TeamObservationReads teamObservations;

    @Autowired
    private ReviewFreshness reviewFreshness;

    @Autowired
    private ReviewIntegrationData reviewData;

    @Autowired
    private TeamStorageData teamData;

    @Autowired
    private TeamSubmissions submissions;

    @Autowired
    private WebTestClient client;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ApplicationContext beans;

    @OwnSpy
    private GitRepositoryManager mirrors;

    /** These reviews read the work record alone, as an install without mirrors does. */
    @BeforeEach
    void reviewWithoutMirrors() {
        runtime.reset();
        doReturn(false).when(mirrors).isEnabled();
    }

    @AfterEach
    void clearContext() {
        WorkspaceContextHolder.clearContext();
    }

    /**
     * What the review left: its status and stop reason, the practice's status and reason, its results and whether each
     * still describes the work, the requests that reached the model provider, and what the runner sent and got.
     */
    private record Reviewed(
            Map<String, @Nullable Object> review,
            Map<String, @Nullable Object> practice,
            List<@Nullable String> outcomes,
            List<Currentness> currentness,
            int modelRequests,
            String calls) {}

    /**
     * The reviews of one team's board, each on the versions that the ones before it left: an earlier version that is
     * reviewed later is outranked, a version stays current until a later one is measured, a changed practice measures
     * the same version again, and a withdrawn version hides its sealed review.
     */
    @Test
    void shouldStillMeasureAPracticePinnedToContract300() {
        assertMeasured(review(
                IdentityProviderType.GITHUB, Asked.BY_REQUEST, Between.NOTHING, Reads.THE_WORK_ON_CONTRACT_3_0_0));
    }

    @Test
    void shouldStillMeasureATeamPracticePinnedToContract310() {
        var board = teamBoard();
        pin(board.practice(), "3.1.0");
        var version = submit(board, null, "Return cups at the counter");

        assertThat(measure(board, request(board, version), version)).isNotNull();
    }

    /** The practice as an earlier release saved it: a version never changes, so only this fixture sets its pin. */
    private void pin(long practice, String contract) {
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = replica");
            assertThat(jdbc.update(
                            "UPDATE practice_version SET definition = jsonb_set(definition, '{reads,contract}',"
                                    + " to_jsonb(CAST(? AS text))) WHERE practice_id = ?",
                            contract,
                            practice))
                    .isOne();
        });
    }

    @Test
    void shouldKeepTheNewestMeasuredVersionOfATeamCurrentAndHideItsReviewOnceItIsWithdrawn() {
        var board = teamBoard();
        jdbc.update(
                "UPDATE practice SET feedback_mode = 'AUTOMATIC' WHERE workspace_id = ? AND id = ?",
                board.workspace(),
                board.practice());
        var earlier = submit(board, null, "Return cups at the counter");
        var newer = submit(board, earlier.itemId(), "Return cups at the entrance");
        assertThat(newer.versionId()).isNotEqualTo(earlier.versionId());
        var newerReview = request(board, newer);
        var newerResultId = measure(board, newerReview, newer);
        var earlierReview = request(board, earlier);
        var earlierResultId = measure(board, earlierReview, earlier);

        assertThat(jdbc.queryForList(
                        "SELECT id FROM review WHERE workspace_id = ? AND id IN (?, ?) ORDER BY ordered_at, id",
                        UUID.class,
                        board.workspace(),
                        newerReview,
                        earlierReview))
                .containsExactly(newerReview, earlierReview);
        var newerSnapshot = reviews.find(board.workspace(), newerReview).orElseThrow();
        var newerResult = resultOf(board, newerResultId);
        assertThat(resultOf(board, earlierResultId).getEndReason()).isEqualTo(ResultEndReason.OUTRANKED);
        assertThat(newerResult.getEndedAt()).isNull();

        // Check the personal gate's freshness decision and read the observation through the team's own path.
        var check = feedbackGate.evaluateComposition(
                newerSnapshot, board.member(), List.of(newerResult), FeedbackDestination.PRACTICE_PAGE);
        assertThat(check.facts().currentVersion()).isTrue();
        assertThat(check.reason()).isEqualTo(FeedbackStopReason.EVIDENCE_NOT_PERMITTED);
        assertThat(teamObservations.read(
                        board.workspace(),
                        board.member(),
                        board.team(),
                        new SubmittedVersions.Ref(newer.itemId(), newer.versionId()),
                        List.of(newerResultId)))
                .containsKey(newerResultId);

        // A later version alone changes nothing: the measured one stays current until the later one is measured too.
        String quote = "Return the withdrawal test cups at the side door";
        var version = submit(board, earlier.itemId(), quote);
        assertThat(reviewFreshness.capturedCurrentness(board.workspace(), newerReview))
                .isEqualTo(Currentness.CURRENT);
        assertThat(freshness.states(board.workspace(), List.of(newerResult)))
                .containsEntry(newerResultId, Currentness.CURRENT);

        long otherWorkspace =
                Objects.requireNonNull(reviewData.scenario().workspace().getId());
        assertThatThrownBy(() -> reviewFreshness.startCurrentness(
                        otherWorkspace, new ReviewAssignmentId(newerReview, board.practice(), newerResult.getItemId())))
                .isInstanceOf(NoSuchElementException.class);

        UUID latest = measure(board, request(board, version), version);

        assertThat(resultOf(board, newerResultId).getEndReason()).isEqualTo(ResultEndReason.REPLACED);
        assertThat(results.findCurrentClaim(
                        board.workspace(), board.practice(), newerResult.getItemId(), null, board.setup()))
                .map(Result::getId)
                .contains(latest);

        // The changed practice reviews the same submitted version again, and its later result stands.
        transactions.executeWithoutResult(status -> practiceVersions.append(
                practices.findById(board.practice()).orElseThrow(),
                DefinitionTestFixtures.withCriteria(DefinitionTestFixtures.teamBoard(), "Return every cup"),
                null));
        var review = request(board, version);
        var result = measure(board, review, version);
        assertThat(resultOf(board, latest).getEndReason()).isEqualTo(ResultEndReason.REPLACED);
        assertThat(resultOf(board, result).getEndedAt()).isNull();

        var status = jdbc.queryForObject(
                "SELECT status FROM review WHERE workspace_id = ? AND id = ?", String.class, board.workspace(), review);
        String token = "mock-jwt-user-sub-" + board.member();
        String reviewPath = "/workspaces/{slug}/reviews/{review}";

        client.delete()
                .uri(
                        "/workspaces/{slug}/team-projects/{team}/versions/{version}",
                        board.slug(),
                        board.team(),
                        version.versionId())
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        var detail = Objects.requireNonNull(client.get()
                .uri(reviewPath, board.slug(), review)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
        assertThat(detail.path("status").asString()).isEqualTo(status);
        assertThat(detail.path("contentState").asString()).isEqualTo("UNAVAILABLE");
        assertThat(detail.path("reviewedVersion").path("versionId").asString())
                .isEqualTo(version.versionId().toString());
        assertThat(detail.path("reviewedVersion").path("number").asInt()).isEqualTo(version.sequence());
        assertThat(detail.path("item").path("label").asString()).isEqualTo("Team work");
        assertThat(detail.path("item").hasNonNull("title")).isFalse();
        assertThat(detail.path("results").isNull()).isTrue();
        assertThat(detail.path("evidence").isEmpty()).isTrue();
        assertThat(detail.toString())
                .doesNotContain(
                        quote,
                        "Cup return",
                        result.toString(),
                        "\"anchor\"",
                        "\"elementId\"",
                        "\"1:1\"",
                        "\"labelAtCapture\"");

        client.get()
                .uri(reviewPath + "/results", board.slug(), review)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isEqualTo(410)
                .expectBody(String.class)
                .value(body -> assertThat(body)
                        .contains("Evidence no longer available")
                        .doesNotContain(
                                quote,
                                result.toString(),
                                "\"anchor\"",
                                "\"elementId\"",
                                "\"1:1\"",
                                "\"labelAtCapture\""));

        // The sweeper has not touched this review. Its anchored result still exists after both reads.
        assertThat(jdbc.queryForObject(
                        "SELECT evidence #>> '{citations,0,anchor,elementId}' FROM result WHERE workspace_id = ? AND"
                                + " id = ?",
                        String.class,
                        board.workspace(),
                        result))
                .isEqualTo("1:1");
    }

    private Result resultOf(TeamBoard board, UUID result) {
        return results.findByIdAndWorkspaceId(result, board.workspace()).orElseThrow();
    }

    /**
     * The version ends between the capture and the start. An expiry and a withdrawal each leave no current work, and the
     * start then withholds the practice in the same way, so the expiry is checked and taken back before the withdrawal.
     */
    @Test
    void shouldWithholdThePracticeWhenItsSubmittedVersionEndsAfterCapture() {
        var board = teamBoard();
        var version = submit(board, null, "Return cups at the counter");
        var review = request(board, version);
        var assignment = new ReviewAssignmentId(review, board.practice(), itemId(board, review));
        var noCurrentWork = new PracticeStartCheck(Currentness.UNVERIFIABLE, "NO_CURRENT_WORK");
        sandbox.prepare(() -> {
            transactions.executeWithoutResult(status -> {
                status.setRollbackOnly();
                jdbc.update(
                        "UPDATE team_item_version SET expires_at = clock_timestamp() WHERE workspace_id = ? AND id = ?",
                        board.workspace(),
                        version.versionId());
                assertThat(reviewFreshness.startCurrentness(board.workspace(), assignment))
                        .as("expired")
                        .isEqualTo(noCurrentWork);
            });
            assertThat(reviewFreshness.startCurrentness(board.workspace(), assignment))
                    .as("neither expired nor withdrawn")
                    .isEqualTo(PracticeStartCheck.current());
            jdbc.update(
                    "UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE workspace_id = ? AND id = ?",
                    board.workspace(),
                    version.versionId());
            assertThat(reviewFreshness.startCurrentness(board.workspace(), assignment))
                    .as("withdrawn")
                    .isEqualTo(noCurrentWork);
        });
        int calls = runtime.modelRequests();

        runtime.settle(review);

        assertThat(runtime.modelRequests()).isEqualTo(calls);
        assertThat(sandbox.calls.stream().map(ReviewSandboxStub.Call::path)).contains("start-practice");
        assertThat(jdbc.queryForList(
                        "SELECT id FROM result WHERE workspace_id = ? AND review_id = ? AND practice_id = ?",
                        UUID.class,
                        board.workspace(),
                        review,
                        board.practice()))
                .isEmpty();
    }

    private record TeamBoard(long workspace, String slug, long member, UUID team, UUID setup, long practice) {}

    private TeamBoard teamBoard() {
        var course = reviewData.scenario(TEAM_BOARD, DefinitionTestFixtures.teamBoard());
        long workspace = Objects.requireNonNull(course.workspace().getId());
        long practice = Objects.requireNonNull(course.practice().getId());
        String slug = course.workspace().getWorkspaceSlug();
        long member = Objects.requireNonNull(reviewData.member(workspace).getId());
        var team = teamData.team(course.workspace(), member);
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", workspace);
        runtime.bindReviewModel(course.workspace());
        var setup = client.post()
                .uri("/workspaces/{slug}/admin/team-projects/{team}/review-setup", slug, team)
                .headers(headers -> headers.setBearerAuth(ReviewIntegrationData.memberToken(course)))
                .bodyValue(Map.of("practiceIds", List.of(practice), "requestKey", UUID.randomUUID()))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(TeamReviewSetupDTO.class)
                .returnResult()
                .getResponseBody();
        return new TeamBoard(
                workspace, slug, member, team, Objects.requireNonNull(setup).id(), practice);
    }

    private TeamSubmissions.Submitted submit(TeamBoard board, @Nullable Long itemId, String text) {
        var document = """
            {"normalizer":"figma-selection/1","elements":[\
            {"id":"1:1","kind":"sticky","parent":null,"text":"%s"}],"limitations":[]}\
            """.formatted(text).getBytes(StandardCharsets.UTF_8);
        return submissions.submit(
                new TeamSubmissions.Sender(board.workspace(), board.team(), board.member()),
                TeamSubmissions.CaptureRoute.PLUGIN_CAPTURE,
                new TeamSubmissions.Draft(
                        itemId, TEAM_BOARD, "figma-selection/1", document, "Cup return", null, null, null),
                UUID.randomUUID());
    }

    private UUID request(TeamBoard board, TeamSubmissions.Submitted version) {
        var requested = client.post()
                .uri("/workspaces/{slug}/team-projects/{team}/reviews", board.slug(), board.team())
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + board.member()))
                .bodyValue(Map.of("setupId", board.setup(), "versionId", version.versionId()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(ReviewRequestedDTO.class)
                .returnResult()
                .getResponseBody();
        return Objects.requireNonNull(requested).reviewId();
    }

    private long itemId(TeamBoard board, UUID review) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT item_id FROM review WHERE workspace_id = ? AND id = ?", Long.class, board.workspace(), review));
    }

    private UUID measure(TeamBoard board, UUID review, TeamSubmissions.Submitted version) {
        long id = itemId(board, review);
        var assignment = new ReviewAssignmentId(review, board.practice(), id);
        sandbox.prepare(() -> assertThat(reviewFreshness.startCurrentness(board.workspace(), assignment))
                .isEqualTo(PracticeStartCheck.current()));
        int calls = runtime.modelRequests();

        runtime.settle(review);

        assertThat(runtime.modelRequests() - calls).isEqualTo(1);
        assertThat(jdbc.queryForList(
                        "SELECT status FROM review_practice"
                                + " WHERE workspace_id = ? AND review_id = ? AND practice_id = ?",
                        String.class,
                        board.workspace(),
                        review,
                        board.practice()))
                .containsExactly("DONE");
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM result WHERE workspace_id = ? AND review_id = ? AND practice_id = ?"
                        + " AND item_version = ? AND outcome = 'MET'",
                UUID.class,
                board.workspace(),
                review,
                board.practice(),
                version.versionId().toString()));
    }

    /**
     * Another workspace measured a practice of the same slug on its own pull request number 32. This workspace's sandbox
     * then starts, asks the model, stages and seals with its own credential, over the real gateway, while the tenancy
     * check throws on any statement that names no workspace. The other workspace's review stays as it was, and no
     * statement was refused, also none that a caller caught and only logged.
     */
    @Test
    void shouldLeaveAnotherWorkspacesReviewAsItWasWhileThisWorkspaceIsMeasured() {
        UUID otherReview = assigneeReview().review();
        var recorded = recorded(otherReview);
        assertThat(recorded).anySatisfy(row -> assertThat(row).containsEntry("outcome", "MET"));
        double refused = TenancyViolations.count(meters);

        var reviewed = review(Between.NOTHING);

        assertMeasured(reviewed);
        assertThat(sandbox.calls).anySatisfy(call -> assertThat(call.path()).isEqualTo("stage-result"));
        assertThat(recorded(otherReview)).isEqualTo(recorded);
        assertThat(TenancyViolations.count(meters)).isEqualTo(refused);
    }

    /** What a review recorded: its status, each practice and membership, its results, and its job's seal. */
    private List<Map<String, @Nullable Object>> recorded(UUID reviewId) {
        var rows = new ArrayList<Map<String, @Nullable Object>>();
        rows.addAll(jdbc.queryForList("SELECT status, stop_reason FROM review WHERE id = ?", reviewId));
        rows.addAll(jdbc.queryForList(
                "SELECT practice_id, status, reason FROM review_practice WHERE review_id = ? ORDER BY practice_id",
                reviewId));
        rows.addAll(jdbc.queryForList(
                "SELECT practice_id, item_id, state, reason FROM review_item WHERE review_id = ?"
                        + " ORDER BY practice_id, item_id",
                reviewId));
        rows.addAll(jdbc.queryForList(
                "SELECT id, outcome, ended_at, end_reason FROM result WHERE review_id = ? ORDER BY id", reviewId));
        rows.addAll(jdbc.queryForList(
                "SELECT id, status, admission_attempt, admission_digest FROM review_job WHERE review_id = ?"
                        + " ORDER BY id",
                reviewId));
        return rows;
    }

    /**
     * The only server is lost while the sandbox measures. The runner exits retryable once its work ends, so the attempt
     * runs again: a lost server is never a finding about the work, nor a failed review.
     */
    @Test
    void shouldRunTheAttemptAgainWhenItsServerIsLostDuringExecution() {
        var lost = new AtomicReference<Map<String, @Nullable Object>>();
        sandbox.loseGatewayDuringNextMeasurement(runId -> {
            lost.set(jdbc.queryForMap(
                    "SELECT j.status AS job, j.exit_code, j.capture IS NOT NULL AS prepared, r.state AS run, r.attempt,"
                            + " v.status AS review, v.stop_reason FROM review_job j JOIN agent_run r ON r.id = j.run_id"
                            + " JOIN review v ON v.id = j.review_id WHERE j.run_id = ?::uuid",
                    runId));
            endBackoff(runId);
        });

        var reviewed = review(IdentityProviderType.GITLAB, Asked.BY_EVENT, Between.NOTHING);

        assertThat(lost.get())
                .as("the lost attempt waits for its next one, with one retry spent: %s", reviewed.calls())
                .containsEntry("job", "QUEUED")
                .containsEntry("exit_code", null)
                .containsEntry("prepared", true)
                .containsEntry("run", "QUEUED")
                .containsEntry("attempt", 1)
                .containsEntry("stop_reason", null);
        assertThat(lost.get().get("review")).isIn("QUEUED", "RUNNING");
        assertMeasured(reviewed);
    }

    @Test
    void shouldWithholdTheEventPracticeWhenACommitReplacesTheOccasion() {
        assertReplaced(review(IdentityProviderType.GITHUB, Asked.BY_EVENT, Between.A_COMMIT_IS_PUSHED));
    }

    /**
     * The mark on the work hides a stored result: the colleague still sees that the review ended, without its words,
     * and their standing no longer counts it. No erasure runs here, so nothing is said about what one deletes (#6208).
     */
    @Test
    void shouldHideAColleaguesResultAndDropItFromTheirStandingWhenTheWorkIsMarkedErased() {
        var measured = assigneeReview();
        var work = measured.work();
        var colleague = measured.assignee();
        var review = measured.review();
        assertColleagueReads(work, colleague, review, "STRENGTH", true);

        assertThat(jdbc.update(
                        "UPDATE issue SET authored_text_erased = TRUE WHERE id = ?",
                        work.pull().getId()))
                .isEqualTo(1);

        assertColleagueReads(work, colleague, review, "NOT_OBSERVED", false);
        assertThat(jdbc.queryForList("SELECT outcome FROM result WHERE review_id = ?", String.class, review))
                .as("the result stays stored")
                .containsExactly("MET");
    }

    /** A measured review of a pull request, by a practice about its assignee, who is a colleague of its author. */
    private record AssigneeReview(Work work, User assignee, UUID review) {}

    /** Made by the first test that needs it. */
    private static @Nullable AssigneeReview assigneeReview;

    private AssigneeReview assigneeReview() {
        AssigneeReview made = assigneeReview;
        if (made != null) return made;
        var work = work(IdentityProviderType.GITHUB);
        var assignee = persistUser("review-colleague-" + UUID.randomUUID());
        ensureMembership(work.workspace(), assignee, Membership.WorkspaceRole.MEMBER);
        jdbc.update(
                "INSERT INTO issue_assignee(issue_id,user_id) VALUES (?,?)",
                work.pull().getId(),
                assignee.getId());
        var practice =
                practice(work.workspace(), PRACTICE_SLUG, AboutRole.ASSIGNEE, List.of(read("scm.pull-request.core")));
        // Only a result of a practice that gives feedback counts toward a standing.
        practice.setFeedbackMode(FeedbackMode.AUTOMATIC);
        practices.saveAndFlush(practice);
        sandbox.prepare(() -> {});
        var review = requested(work, practice);
        runtime.settle(review);
        made = new AssigneeReview(work, assignee, review);
        assigneeReview = made;
        return made;
    }

    private void assertColleagueReads(Work work, User colleague, UUID review, String standing, boolean words) {
        var token = "mock-jwt-user-sub-" + accountId(colleague);
        var slug = work.workspace().getWorkspaceSlug();
        var standings = colleagueRead("/workspaces/{slug}/practices/standings", slug, token);
        assertThat(standings
                        .valueStream()
                        .filter(entry -> entry.path("slug").asString().equals(PRACTICE_SLUG))
                        .map(entry -> entry.path("standing").asString()))
                .containsExactly(standing);
        var listed = colleagueRead("/workspaces/{slug}/practice-profile/reviews", slug, token)
                .path("content")
                .path(0);
        assertThat(listed.path("review").path("id").asString()).isEqualTo(review.toString());
        assertThat(listed.path("results").path(0).path("outcome").asString()).isEqualTo("MET");
        assertThat(listed.path("results").path(0).hasNonNull("summary")).isEqualTo(words);
    }

    private JsonNode colleagueRead(String path, String slug, String token) {
        return Objects.requireNonNull(client.get()
                .uri(path, slug)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    private void assertReplaced(Reviewed reviewed) {
        assertThat(sandbox.calls)
                .as("the practice does not start on work it no longer shows: %s", reviewed.calls())
                .anySatisfy(call -> assertThat(call.path() + " " + call.body())
                        .contains("start-practice")
                        .contains("\"current\":false"))
                .noneSatisfy(call -> assertThat(call.path()).isEqualTo("completions"));
        assertThat(reviewed.practice())
                .as(reviewed.calls())
                .containsEntry("status", "WITHHELD")
                .containsEntry("reason", "SOURCES_MOVED");
        assertThat(reviewed.outcomes()).isEmpty();
        assertThat(reviewed.modelRequests()).isZero();
        assertThat(reviewed.review())
                .as("the review says the practice's sources moved, not that its runtime fell short")
                .containsEntry("status", "PARTIAL")
                .containsEntry("stop_reason", "SOURCES_MOVED");
    }

    private void assertMeasured(Reviewed reviewed) {
        assertThat(sandbox.calls)
                .as("the practice starts, asks the model and is admitted: %s", reviewed.calls())
                .anySatisfy(call -> assertThat(call.path() + " " + call.body())
                        .contains("start-practice")
                        .contains("\"current\":true"))
                .anySatisfy(call -> assertThat(call.path()).isEqualTo("completions"))
                .anySatisfy(call -> assertThat(call.path()).isEqualTo("admit-results"));
        assertThat(reviewed.practice()).as(reviewed.calls()).containsEntry("status", "DONE");
        assertThat(reviewed.practice())
                .as("an item review reviews the item itself")
                .containsEntry("level", "ITEM");
        assertThat(reviewed.outcomes()).as(reviewed.calls()).containsExactly("MET");
        assertThat(reviewed.review()).containsEntry("status", "COMPLETE").containsEntry("stop_reason", null);
        assertThat(reviewed.currentness())
                .as("the feedback still describes the work, so it can be delivered and shown")
                .containsExactly(Currentness.CURRENT);
        assertThat(reviewed.modelRequests())
                .as("the proxy reached the provider once")
                .isEqualTo(1);
    }

    private Reviewed review(Between between) {
        return review(IdentityProviderType.GITHUB, Asked.BY_REQUEST, between);
    }

    /**
     * A capture reads what its open practices declare, so a retry whose remaining practices read only the code once
     * captured no work record and could not prepare. Every practice's inputs carry that record, so the capture still
     * reads its source. Git checkouts are off here, so the practice requires the discussion instead of the diff.
     */
    @Test
    void shouldMeasureThePracticeWhenNoOpenPracticeReadsTheWorkRecord() {
        var reviewed = review(IdentityProviderType.GITHUB, Asked.BY_REQUEST, Between.NOTHING, Reads.NOT_THE_RECORD);
        // The stub cites the work record, which this practice does not declare, so admission withholds that citation.
        // What matters here is that the attempt prepares, starts the practice and asks the model.
        assertThat(sandbox.calls)
                .as("the attempt prepares and measures: %s", reviewed.calls())
                .anySatisfy(call -> assertThat(call.path() + " " + call.body())
                        .contains("start-practice")
                        .contains("\"current\":true"))
                .anySatisfy(call -> assertThat(call.path()).isEqualTo("completions"));
        assertThat(reviewed.modelRequests()).isEqualTo(1);
    }

    @Test
    void shouldCreateNoJobAndNoRunWhenSelectionWithholdsEveryPractice() {
        var work = work(IdentityProviderType.GITHUB);
        var assignee = practice(
                work.workspace(), "about-its-assignee", AboutRole.ASSIGNEE, List.of(read("scm.pull-request.core")));
        var checks = practice(
                work.workspace(),
                "waits-for-its-checks",
                AboutRole.AUTHOR,
                List.of(
                        read("scm.pull-request.core"),
                        new PracticeReadSource(PullRequestChecksRecord.KIND, ReadNeed.REQUIRED)));

        UUID reviewId = requested(work, assignee, checks);

        assertThat(reviewRow(reviewId))
                .containsEntry("status", "PARTIAL")
                .containsEntry("stop_reason", "READINESS_REFUSED");
        assertThat(membership(reviewId, assignee))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "ROLE_UNAVAILABLE");
        assertThat(membership(reviewId, checks))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "NO_CHECKS_REPORTED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review_job WHERE review_id = ?", Long.class, reviewId))
                .isZero();
        assertThat(runs(work)).isZero();
        assertNoResultAndNoFeedback(work, reviewId);
    }

    /**
     * ADR 0125 decision 1: the answer is the same for In-house and No AI. The workspace has only a model that is not
     * declared In-house. The author's choice also covers the practice that is about nobody.
     */
    @ParameterizedTest
    @EnumSource(
            value = AiChoice.class,
            names = {"NO_AI", "IN_HOUSE_ONLY"})
    void shouldAnswerAnotherRequesterAlikeWhenTheAuthorChoseNoAiOrInHouse(AiChoice choice) {
        var work = work(IdentityProviderType.GITHUB);
        var author = practice(work.workspace(), Reads.THE_WORK);
        var nobody = practice(work.workspace(), "about-nobody", null, List.of(read("scm.pull-request.core")));
        User requester = member(work, "requester", Membership.WorkspaceRole.ADMIN);
        choose(work.developer(), choice);

        UUID reviewId = requestedBy(requester, work, author, nobody);

        assertThat(reviewRow(reviewId))
                .containsEntry("status", "PARTIAL")
                .containsEntry("stop_reason", "READINESS_REFUSED");
        assertThat(jdbc.queryForList(
                        "SELECT state, reason, detail::text AS detail FROM review_item WHERE review_id = ?", reviewId))
                .hasSize(2)
                .allSatisfy(row -> assertThat(row)
                        .containsEntry("state", "WITHHELD")
                        .containsEntry("reason", "ROLE_UNAVAILABLE")
                        .containsEntry("detail", "{\"developerId\": null}"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review_job WHERE review_id = ?", Long.class, reviewId))
                .isZero();
        assertNoResultAndNoFeedback(work, reviewId);
    }

    /** An outage comes before anybody's choice, whichever kind of model is off and also when the budget is spent. */
    @ParameterizedTest
    @CsvSource({"NO_AI,UNDECLARED", "IN_HOUSE_ONLY,UNDECLARED", "NO_AI,IN_HOUSE", "IN_HOUSE_ONLY,IN_HOUSE"})
    void shouldAnswerEverybodyAlikeWhenNoModelIsReady(AiChoice choice, String tier) {
        var work = work(IdentityProviderType.GITHUB);
        var author = practice(work.workspace(), Reads.THE_WORK);
        User requester = member(work, "requester", Membership.WorkspaceRole.ADMIN);
        choose(work.developer(), choice);
        spendTheBudget(work);
        assertThat(jdbc.update(
                        "UPDATE workspace_model_assignment SET enabled = false, data_handling_tier = ?"
                                + " WHERE workspace_id = ?",
                        tier,
                        work.workspace().getId()))
                .isPositive();

        for (User asking : List.of(requester, work.developer()))
            assertThatThrownBy(() -> requestedBy(asking, work, author))
                    .isInstanceOfSatisfying(
                            ReviewRequestRejected.class,
                            rejected -> assertThat(rejected.reason())
                                    .isEqualTo(ReviewRequestRejected.Reason.MODEL_UNAVAILABLE));
    }

    /** The reply to a comment is public, so what else would stop the review must not tell the two choices apart. */
    @ParameterizedTest
    @CsvSource({"NO_AI,true", "IN_HOUSE_ONLY,true", "NO_AI,false", "IN_HOUSE_ONLY,false"})
    void shouldReplyToTheAuthorAlikeWhenTheBudgetIsSpentOrNoPracticeIsInUse(AiChoice choice, boolean budgetSpent) {
        var work = work(IdentityProviderType.GITHUB);
        if (budgetSpent) {
            practice(work.workspace(), Reads.THE_WORK);
            spendTheBudget(work);
        }
        choose(work.developer(), choice);
        // Only a person who has signed in can ask by a comment.
        jdbc.update("UPDATE account SET status = 'ACTIVE' WHERE id = ?", accountId(work.developer()));
        var replies = mock(ReviewCommandReplies.class);
        var commands = new ReviewCommandListener(
                requests, replies, mock(ReviewRepository.class), mock(ReviewItemRepository.class), mock());

        commands.on(new BotCommandReceivedEvent(
                IntegrationKind.GITHUB,
                work.workspace().getId(),
                work.item().itemId(),
                work.developer().getProviderId(),
                work.developer().getNativeId(),
                44L,
                "address"));

        verify(replies)
                .reply(
                        IntegrationKind.GITHUB,
                        "44",
                        work.workspace().getId(),
                        work.item().itemId(),
                        "address",
                        "Hephaestus did not start a review: an AI review is not available for this pull request now.");
    }

    private void spendTheBudget(Work work) {
        assertThat(jdbc.update(
                        "UPDATE workspace SET monthly_llm_budget_usd = 0, monthly_byo_llm_budget_usd = 0 WHERE id = ?",
                        work.workspace().getId()))
                .isEqualTo(1);
    }

    @Test
    void shouldTellAnInHouseAuthorThatTheirChoiceKeepsTheModelFromTheirWork() {
        var work = work(IdentityProviderType.GITHUB);
        var author = practice(work.workspace(), Reads.THE_WORK);
        var assignee = practice(
                work.workspace(), "about-its-assignee", AboutRole.ASSIGNEE, List.of(read("scm.pull-request.core")));
        choose(work.developer(), AiChoice.IN_HOUSE_ONLY);

        assertThatThrownBy(() -> requested(work, author, assignee))
                .isInstanceOfSatisfying(ReviewRequestRejected.class, refusal -> {
                    assertThat(refusal.reason()).isEqualTo(ReviewRequestRejected.Reason.MEMBER_AI_DECLINED);
                    assertThat(refusal.getBody().getProperties())
                            .containsEntry("label", ReviewRefusal.OWN_AI_CHOICE.label());
                });
    }

    /** In-house limits the reviews of the person's own work. They can still ask for a review of a teammate's. */
    @Test
    void shouldReviewATeammatesWorkWhenThePersonWhoAsksChoseInHouse() {
        var work = work(IdentityProviderType.GITHUB);
        var author = practice(work.workspace(), Reads.THE_WORK);
        User requester = member(work, "requester", Membership.WorkspaceRole.ADMIN);
        choose(requester, AiChoice.IN_HOUSE_ONLY);

        UUID reviewId = requestedBy(requester, work, author);

        assertThat(membership(reviewId, author)).containsEntry("state", "LISTED");
    }

    /** The choice of a person who only holds a role covers the practice about them, and not the author's review. */
    @Test
    void shouldReviewTheAuthorsWorkWhenOnlyTheAssigneeChoseInHouse() {
        var work = work(IdentityProviderType.GITHUB);
        var author = practice(work.workspace(), Reads.THE_WORK);
        var about = practice(
                work.workspace(), "about-its-assignee", AboutRole.ASSIGNEE, List.of(read("scm.pull-request.core")));
        User assignee = member(work, "assignee", Membership.WorkspaceRole.MEMBER);
        jdbc.update(
                "INSERT INTO issue_assignee(issue_id,user_id) VALUES (?,?)",
                work.pull().getId(),
                assignee.getId());
        choose(assignee, AiChoice.IN_HOUSE_ONLY);

        UUID reviewId = requested(work, author, about);

        assertThat(membership(reviewId, author)).containsEntry("state", "LISTED");
        assertThat(membership(reviewId, about))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "ROLE_UNAVAILABLE");
    }

    private User member(Work work, String name, Membership.WorkspaceRole role) {
        User saved = persistUser(name + "-" + UUID.randomUUID());
        saved.setProviderId(work.developer().getProviderId());
        User member = users.saveAndFlush(saved);
        ensureMembership(work.workspace(), member, role);
        return member;
    }

    private void choose(User user, AiChoice choice) {
        assertThat(jdbc.update(
                        "UPDATE account SET ai_choice = ?, ai_choice_at = now() WHERE id = ?",
                        choice.name(),
                        accountId(user)))
                .isEqualTo(1);
    }

    /** An admin stops one practice while the review waits. The other one is measured, and the resume adds no review. */
    @Test
    void shouldMeasureOnlyTheActivePracticeWhenAnotherWasStoppedWhileTheReviewWaited() {
        var work = work(IdentityProviderType.GITHUB);
        var active = practice(work.workspace(), Reads.THE_WORK);
        var stopped = practice(
                work.workspace(), "stopped-meanwhile", AboutRole.AUTHOR, List.of(read("scm.pull-request.core")));
        sandbox.prepare(() -> {});
        UUID reviewId = requested(work, active, stopped);
        assertThat(membership(reviewId, stopped)).containsEntry("state", "LISTED");

        setState(work, stopped, PracticeState.STOPPED);
        runtime.settle(reviewId);

        assertThat(sandbox.calls)
                .as("only the active practice starts")
                .filteredOn(call -> call.path().equals("start-practice"))
                .singleElement()
                .satisfies(call -> assertThat(call.body()).contains(active.getSlug()));
        assertThat(membership(reviewId, active)).containsEntry("state", "JUDGED");
        assertThat(membership(reviewId, stopped))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "PRACTICE_STOPPED");
        assertThat(practicesWithResults(work, reviewId)).containsExactly(active.getId());

        setState(work, stopped, PracticeState.ACTIVE);
        assertThat(reviewsOf(work)).containsExactly(reviewId);
    }

    /** The resume comes before the queued review starts, and the review still leaves the practice out. */
    @Test
    void shouldEndAQueuedReviewWithoutAModelCallWhenItsOnlyPracticeWasStoppedAndResumed() {
        var work = work(IdentityProviderType.GITHUB);
        var practice = practice(work.workspace(), Reads.THE_WORK);
        sandbox.prepare(() -> {});
        int providerRequests = runtime.modelRequests();
        UUID reviewId = requested(work, practice);

        setState(work, practice, PracticeState.STOPPED);
        setState(work, practice, PracticeState.ACTIVE);
        runtime.settle(reviewId);

        assertCompletedWithoutMeasurement(reviewId, 0);
        assertThat(runtime.modelRequests()).isEqualTo(providerRequests);
        assertThat(membership(reviewId, practice))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "PRACTICE_STOPPED");
        assertThat(reviewRow(reviewId)).containsEntry("status", "PARTIAL");
        assertNoResultAndNoFeedback(work, reviewId);
        assertThat(reviewsOf(work)).containsExactly(reviewId);
    }

    /** No review of the item waits, so the stopped practice alone decides the refusal. */
    @Test
    void shouldRefuseARequestWhileItsOnlyPracticeIsStoppedAndReviewItAfterTheResume() {
        var work = work(IdentityProviderType.GITHUB);
        var practice = practice(work.workspace(), Reads.THE_WORK);
        sandbox.prepare(() -> {});

        setState(work, practice, PracticeState.STOPPED);
        assertThatThrownBy(() -> requested(work, practice))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        refusal -> assertThat(refusal.eventReason()).isEqualTo(ReviewRequestReason.NO_ACTIVE_PRACTICE));
        assertThat(reviewsOf(work)).isEmpty();

        setState(work, practice, PracticeState.ACTIVE);
        UUID reviewId = requested(work, practice);
        runtime.settle(reviewId);

        assertThat(membership(reviewId, practice)).containsEntry("state", "JUDGED");
        assertThat(reviewsOf(work)).containsExactly(reviewId);
    }

    /** The stop comes after the capture: the review finishes with its result. */
    @Test
    void shouldFinishARunningReviewWhenItsPracticeIsStopped() {
        var work = work(IdentityProviderType.GITHUB);
        var practice = practice(work.workspace(), Reads.THE_WORK);
        sandbox.prepare(() -> setState(work, practice, PracticeState.STOPPED));

        UUID reviewId = requested(work, practice);
        runtime.settle(reviewId);

        assertThat(membership(reviewId, practice)).containsEntry("state", "JUDGED");
        assertThat(practicesWithResults(work, reviewId)).containsExactly(practice.getId());
        assertThat(reviewRow(reviewId)).containsEntry("status", "COMPLETE").containsEntry("stop_reason", null);
    }

    private void setState(Work work, Practice practice, PracticeState state) {
        practiceService.setState(
                WorkspaceContext.fromWorkspace(work.workspace(), Set.of(), null), practice.getSlug(), state);
    }

    private List<@Nullable UUID> reviewsOf(Work work) {
        return jdbc.queryForList(
                "SELECT id FROM review WHERE workspace_id = ?",
                UUID.class,
                work.workspace().getId());
    }

    /**
     * Selection withholds one practice for its role. The mirror has not read the whole discussion, so capture withholds
     * another, which requires it whole. The third concerns only a merge, so capture admits that it does not apply to
     * open work. No sandbox measures, and no feedback composition runs for a review that measured nothing new.
     */
    @Test
    void shouldCompleteTheAttemptWithoutASandboxWhenNoPracticeIsLeftToMeasure() {
        var work = work(IdentityProviderType.GITHUB);
        var assignee = practice(
                work.workspace(), "about-its-assignee", AboutRole.ASSIGNEE, List.of(read("scm.pull-request.core")));
        var whole = wholeDiscussion(work);
        var merged = concernsAMerge(work);
        sandbox.prepare(() -> {});
        int providerRequests = runtime.modelRequests();

        UUID reviewId = requested(work, assignee, whole, merged);
        runtime.settle(reviewId);

        assertCompletedWithoutMeasurement(reviewId, 0);
        assertThat(jdbc.queryForList(
                        "SELECT kind || '/' || state || '/' || coalesce(stop_reason, '') FROM agent_run"
                                + " WHERE workspace_id = ? ORDER BY created_at",
                        String.class,
                        work.workspace().getId()))
                .as(sandbox.calls.toString())
                .containsExactly("REVIEW/ENDED/COMPLETED");
        assertThat(runtime.modelRequests()).isEqualTo(providerRequests);
        assertThat(membership(reviewId, assignee))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "ROLE_UNAVAILABLE");
        assertThat(membership(reviewId, whole))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "READINESS_REFUSED");
        assertThat(reviewRow(reviewId))
                .containsEntry("status", "PARTIAL")
                .containsEntry("stop_reason", "READINESS_REFUSED");
        assertThat(practicesWithResults(work, reviewId)).containsExactly(merged.getId());
        assertThat(jdbc.queryForList("SELECT outcome FROM result WHERE review_id = ?", String.class, reviewId))
                .containsExactly("DOES_NOT_APPLY");
        assertNoFeedback(work, reviewId);
    }

    private Practice concernsAMerge(Work work) {
        return practice(
                work.workspace(),
                "concerns-a-merge",
                AboutRole.AUTHOR,
                List.of(read("scm.pull-request.core")),
                new AppliesWhen(
                        List.of(new AppliesWhenClause(null, null, null, true)), "The pull request is not merged."));
    }

    private List<@Nullable Long> practicesWithResults(Work work, UUID reviewId) {
        return jdbc.queryForList(
                "SELECT practice_id FROM result WHERE workspace_id = ? AND review_id = ?",
                Long.class,
                work.workspace().getId(),
                reviewId);
    }

    private void assertNoResultAndNoFeedback(Work work, UUID reviewId) {
        assertThat(practicesWithResults(work, reviewId)).isEmpty();
        assertNoFeedback(work, reviewId);
    }

    private void assertNoFeedback(Work work, UUID reviewId) {
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM feedback WHERE workspace_id = ? AND review_id = ?",
                        Long.class,
                        work.workspace().getId(),
                        reviewId))
                .isZero();
    }

    /**
     * The deadline leaves two of three practices open, and the discussion moves. The continuation costs no retry and
     * leans on each practice's own start check: it measures the one that does not read the discussion, and withholds the
     * other, whose discussion moves again between the continuation's capture and its start.
     */
    @Test
    void shouldMeasureWhatTheDeadlineLeftOpenInAFreeContinuationButNotWhatMovesAtItsStart() throws Exception {
        var work = work(IdentityProviderType.GITHUB);
        // The runner takes the practices in the order of their slugs.
        var staged = practice(work.workspace(), "a-practice", AboutRole.AUTHOR, List.of(read("scm.pull-request.core")));
        var open = practice(work.workspace(), "b-practice", AboutRole.AUTHOR, List.of(read("scm.pull-request.core")));
        var moving = practice(
                work.workspace(),
                "c-practice",
                AboutRole.AUTHOR,
                List.of(read("scm.pull-request.core"), read("scm.general-review-comments")));
        sandbox.prepare(() -> {});
        UUID reviewId = requested(work, staged, open, moving);
        UUID measuringRun = Objects.requireNonNull(
                jdbc.queryForObject("SELECT run_id FROM review_job WHERE review_id = ?", UUID.class, reviewId));
        sandbox.reachDeadlineAfterNextStage(() -> {
            assertThat(states(reviewId, staged, open, moving)).containsExactly("STAGED", "LISTED", "LISTED");
            remark(work.pull(), work.developer(), "A remark after staging", "2026-10-01T12:00:00Z");
            assertThat(reviewFreshness.capturedCurrentness(work.workspace().getId(), reviewId))
                    .isEqualTo(Currentness.STALE);
        });

        runtime.dispatch(work.workspace().getId());
        sandbox.drive(reviewId);

        assertThat(jdbc.queryForMap(
                        "SELECT state, stop_reason, attempt AS spent, lease_epoch FROM agent_run WHERE id = ?",
                        measuringRun))
                .as("the measuring run queues its second attempt without spending a retry")
                .containsEntry("state", "QUEUED")
                .containsEntry("stop_reason", null)
                .containsEntry("spent", 0)
                .containsEntry("lease_epoch", 1);
        assertThat(jdbc.queryForObject("SELECT run_id FROM review_job WHERE review_id = ?", UUID.class, reviewId))
                .isEqualTo(measuringRun);
        assertThat(reviewRow(reviewId)).containsEntry("status", "QUEUED");
        assertThat(states(reviewId, staged, open, moving)).containsExactly("STAGED", "LISTED", "LISTED");
        int providerRequests = runtime.modelRequests();
        sandbox.prepare(() ->
                remark(work.pull(), work.developer(), "A remark at the continuation's start", "2026-10-01T12:05:00Z"));

        runtime.settle(reviewId);

        assertThat(runtime.modelRequests() - providerRequests)
                .as("the continuation asks the model about the open practice, and nothing about the moved one")
                .isEqualTo(1);
        assertThat(states(reviewId, staged, open)).containsExactly("JUDGED", "JUDGED");
        assertThat(membership(reviewId, moving))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "SOURCES_MOVED");
        assertThat(practicesWithResults(work, reviewId)).containsExactlyInAnyOrder(staged.getId(), open.getId());
        assertThat(reviewRow(reviewId))
                .containsEntry("status", "PARTIAL")
                .containsEntry("stop_reason", "SOURCES_MOVED");
    }

    private List<@Nullable Object> states(UUID reviewId, Practice... practices) {
        return Arrays.stream(practices)
                .<@Nullable Object>map(
                        practice -> membership(reviewId, practice).get("state"))
                .toList();
    }

    /**
     * A push between the attempt that staged one practice and its continuation moves the version. The continuation
     * cannot pin it, so it seals what the first attempt staged and owes the open practice.
     */
    @Test
    void shouldAdmitTheStagedPracticeWhenAPushMovesTheVersionBeforeTheContinuation() throws Exception {
        var work = work(IdentityProviderType.GITHUB);
        var first = practice(work.workspace(), Reads.THE_WORK);
        var second = practice(
                work.workspace(), "another-practice", AboutRole.AUTHOR, List.of(read("scm.pull-request.core")));
        sandbox.prepare(() -> {});
        UUID reviewId = requested(work, first, second);
        sandbox.reachDeadlineAfterNextStage(() -> jdbc.update(
                "UPDATE issue SET head_ref_oid=? WHERE id=?",
                "c".repeat(40),
                work.pull().getId()));

        runtime.settle(reviewId);

        assertThat(jdbc.queryForList(
                        "SELECT status FROM review_practice WHERE review_id = ? ORDER BY status",
                        String.class,
                        reviewId))
                .as("the staged practice keeps its result, and the open one is withheld")
                .containsExactly("DONE", "WITHHELD");
        assertThat(jdbc.queryForList(
                        "SELECT reason FROM review_item WHERE review_id = ? AND state = 'WITHHELD'",
                        String.class,
                        reviewId))
                .containsExactly("NOT_RUN");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM result WHERE review_id = ?", Integer.class, reviewId))
                .isEqualTo(1);
    }

    /**
     * The only server crashes after the attempt staged its practice and before it sealed, and the pull request moves on.
     * The next attempt finds no open practice. It seals the staged result without a sandbox and without capturing the
     * work again, and composes its feedback from the inputs that staging kept: those of the
     * version it measured. Nothing fails. Selection withheld the review's other practice, which neither attempt starts.
     */
    @Test
    void shouldComposeWhatALostAttemptStagedWhenTheWorkMovedOnBeforeTheNextAttempt() {
        var work = work(IdentityProviderType.GITHUB);
        var practice = practice(work.workspace(), Reads.THE_WORK);
        var assignee = practice(
                work.workspace(), "about-its-assignee", AboutRole.ASSIGNEE, List.of(read("scm.pull-request.core")));
        sandbox.prepare(() -> {});
        sandbox.crashAfterNextStage(runId -> {
            jdbc.update(
                    "UPDATE issue SET head_ref_oid = ? WHERE id = ?",
                    "c".repeat(40),
                    work.pull().getId());
            expireLease(runId);
        });
        int providerRequests = runtime.modelRequests();

        UUID reviewId = requested(work, practice, assignee);
        assertThat(membership(reviewId, practice)).containsEntry("state", "LISTED");
        assertThat(membership(reviewId, assignee))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "ROLE_UNAVAILABLE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review_job WHERE review_id = ?", Long.class, reviewId))
                .isEqualTo(1);
        assertThat(runs(work)).isEqualTo(1);

        runtime.settle(reviewId);

        assertComposedWithoutMeasurement(reviewId, work);
        assertThat(sandbox.calls)
                .as("only the ready practice starts")
                .filteredOn(call -> call.path().equals("start-practice"))
                .singleElement()
                .satisfies(call -> assertThat(call.body()).contains(practice.getSlug()));
        assertThat(membership(reviewId, practice)).containsEntry("state", "JUDGED");
        assertThat(membership(reviewId, assignee))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "ROLE_UNAVAILABLE");
        assertThat(practicesWithResults(work, reviewId)).containsExactly(practice.getId());
        assertThat(runtime.modelRequests() - providerRequests).isEqualTo(1);
        // The composition completed from the inputs that staging kept; with nothing to repair, its end releases them.
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(jdbc.queryForObject(
                                "SELECT count(*) FROM review_composition_basis b JOIN review_job j ON j.id = b.job_id"
                                        + " WHERE j.review_id = ?",
                                Long.class,
                                reviewId))
                        .isZero());
        assertThat(reviewRow(reviewId))
                .as("a practice withheld on purpose is not a runtime that fell short")
                .containsEntry("status", "PARTIAL")
                .containsEntry("stop_reason", "READINESS_REFUSED");
    }

    /**
     * The only server crashes after the attempt staged its practice, and the staged copy expires before the next
     * attempt. That attempt finds no open practice, and its seal refuses the staged result. The seal admits only that
     * the other practice does not apply: nothing new was measured, so no feedback composition runs.
     */
    @Test
    void shouldCompleteWithoutCompositionWhenTheSealRefusesWhatALostAttemptStaged() {
        var work = work(IdentityProviderType.GITHUB);
        var practice = practice(work.workspace(), Reads.THE_WORK);
        var merged = concernsAMerge(work);
        sandbox.prepare(() -> {});
        sandbox.crashAfterNextStage(runId -> {
            assertThat(jdbc.update(
                            "UPDATE review_item SET staged_payload = jsonb_set(staged_payload, '{evidence,expiresAt}',"
                                    + " to_jsonb(CAST(? AS text))) WHERE practice_id = ? AND state = 'STAGED'",
                            Instant.now().minusSeconds(1).toString(),
                            practice.getId()))
                    .isEqualTo(1);
            expireLease(runId);
        });

        UUID reviewId = requested(work, practice, merged);
        runtime.settle(reviewId);

        assertThat(jdbc.queryForList(
                        "SELECT kind || '/' || state || '/' || coalesce(stop_reason, '') FROM agent_run"
                                + " WHERE workspace_id = ? ORDER BY created_at",
                        String.class,
                        work.workspace().getId()))
                .as(sandbox.calls.toString())
                .containsExactly("REVIEW/ENDED/COMPLETED");
        assertThat(membership(reviewId, practice))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "COPY_AUTHORITY_UNAVAILABLE");
        assertThat(jdbc.queryForList("SELECT outcome FROM result WHERE review_id = ?", String.class, reviewId))
                .containsExactly("DOES_NOT_APPLY");
        assertThat(jdbc.queryForMap("SELECT status, error_message FROM review_job WHERE review_id = ?", reviewId))
                .containsEntry("status", "COMPLETED")
                .containsEntry("error_message", null);
    }

    /**
     * The only server crashes after the attempt staged one of its two practices. The other was still open after the crash, and the next capture finds it not ready: the staged
     * result is still composed, and the other practice keeps its readiness reason.
     */
    @Test
    void shouldComposeWhatALostAttemptStagedWhenCaptureReadinessWithholdsTheRest() {
        var work = work(IdentityProviderType.GITHUB);
        discussionReadWhole(work, true);
        var first = wholeDiscussion(work, "reads-the-whole-discussion");
        var second = wholeDiscussion(work, "reads-the-whole-discussion-too");
        sandbox.prepare(() -> {});
        sandbox.crashAfterNextStage(runId -> {
            discussionReadWhole(work, false);
            expireLease(runId);
        });
        int providerRequests = runtime.modelRequests();

        UUID reviewId = requested(work, first, second);
        runtime.settle(reviewId);

        assertComposedWithoutMeasurement(reviewId, work);
        assertThat(List.of(membership(reviewId, first), membership(reviewId, second)))
                .extracting(member -> member.get("state") + "/" + member.get("reason"))
                .containsExactlyInAnyOrder("JUDGED/null", "WITHHELD/READINESS_REFUSED");
        assertThat(reviewRow(reviewId))
                .containsEntry("status", "PARTIAL")
                .containsEntry("stop_reason", "READINESS_REFUSED");
        assertThat(runtime.modelRequests() - providerRequests).isEqualTo(1);
    }

    /**
     * The work changes between the capture and the practice start, so the start withholds the practice as replaced.
     * Then the only server is lost before the attempt seals, and the next attempt finds no open practice.
     */
    @Test
    void shouldCompleteTheNextAttemptWithoutASandboxWhenEveryPracticeEndedAtItsStart() {
        var work = work(IdentityProviderType.GITHUB);
        var practice = practice(work.workspace(), Reads.THE_WORK);
        sandbox.prepare(() -> remark(work.pull(), work.developer(), "A later remark", "2026-10-01T12:00:00Z"));
        var lost = new AtomicReference<Map<String, @Nullable Object>>();
        sandbox.loseGatewayBeforeNextSeal(runId -> {
            lost.set(jdbc.queryForMap(
                    "SELECT j.status AS job, r.state AS run, r.attempt FROM review_job j"
                            + " JOIN agent_run r ON r.id = j.run_id WHERE j.run_id = ?::uuid",
                    runId));
            endBackoff(runId);
        });
        int providerRequests = runtime.modelRequests();

        UUID reviewId = requested(work, practice);
        runtime.settle(reviewId);

        assertThat(sandbox.calls)
                .as("the first attempt starts the practice, and the start withholds it")
                .anySatisfy(call -> assertThat(call.path() + " " + call.body())
                        .contains("start-practice")
                        .contains("\"current\":false"));
        assertThat(lost.get())
                .as("the lost attempt waits for its next one, with one retry spent")
                .containsEntry("job", "QUEUED")
                .containsEntry("run", "QUEUED")
                .containsEntry("attempt", 1);
        assertCompletedWithoutMeasurement(reviewId, 1);
        assertThat(runtime.modelRequests()).isEqualTo(providerRequests);
        assertThat(membership(reviewId, practice))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "SOURCES_MOVED");
        assertThat(reviewRow(reviewId))
                .containsEntry("status", "PARTIAL")
                .containsEntry("stop_reason", "SOURCES_MOVED");
    }

    /**
     * The attempt ended while it prepared: its job completed with no error, and its run ended completed. No sandbox
     * measured, and the attempt spent no retry: the run's spent attempts stay at {@code spent}.
     */
    private void assertCompletedWithoutMeasurement(UUID reviewId, int spent) {
        assertThat(jdbc.queryForMap(
                        "SELECT j.status AS job, j.error_message, j.execution_started_at, r.state AS run,"
                                + " r.stop_reason AS run_stop, r.attempt AS spent"
                                + " FROM review_job j JOIN agent_run r ON r.id = j.run_id WHERE j.review_id = ?",
                        reviewId))
                .as(sandbox.calls.toString())
                .containsEntry("job", "COMPLETED")
                .containsEntry("error_message", null)
                .containsEntry("execution_started_at", null)
                .containsEntry("run", "ENDED")
                .containsEntry("run_stop", "COMPLETED")
                .containsEntry("spent", spent);
        assertThat(sandbox.calls)
                .as("the attempt stops at its preparation")
                .anySatisfy(
                        call -> assertThat(call.path() + " " + call.status()).isEqualTo("context 409"))
                .noneSatisfy(call -> assertThat(call.path()).isIn("completions", "stage-result", "admit-results"));
    }

    /**
     * An admin starts a trial and loses the role while it runs. The workspace asked for the trial, so it runs to its end.
     * Only an admin can read what it found, at the time of the read, and a trial sends no feedback.
     */
    @Test
    void shouldFinishATrialAndShowNothingOfItToItsRequesterWhoIsNoAdminAnyMore() {
        var work = work(IdentityProviderType.GITHUB);
        long workspace = work.workspace().getId();
        var practice = practice(work.workspace(), Reads.THE_WORK);
        var admin = persistUser("trial-admin-" + UUID.randomUUID());
        ensureMembership(work.workspace(), admin, Membership.WorkspaceRole.ADMIN);
        long account = accountId(admin);
        UUID trial = reviews.request(ReviewRequest.builder()
                .workspaceId(workspace)
                .itemId(work.item().itemId())
                .kind(ReviewKind.ITEM)
                .origin(ReviewOrigin.TRIAL)
                .requestedById(account)
                .practiceIds(List.of(practice.getId()))
                .build());
        sandbox.prepare(() -> {
            readTrial(work, trial, account).expectStatus().isOk().expectBody(Void.class);
            jdbc.update(
                    "UPDATE membership SET role = 'MEMBER' WHERE workspace_id = ? AND account_id = ?",
                    workspace,
                    account);
        });

        runtime.settle(trial);

        assertThat(reviewRow(trial)).containsEntry("status", "COMPLETE").containsEntry("stop_reason", null);
        assertThat(membership(trial, practice)).containsEntry("state", "TRIED");
        readTrial(work, trial, account).expectStatus().isForbidden().expectBody(Void.class);
        assertNoResultAndNoFeedback(work, trial);
    }

    private WebTestClient.ResponseSpec readTrial(Work work, UUID trial, long account) {
        return client.get()
                .uri(
                        "/workspaces/{slug}/practice-trials/{trial}",
                        work.workspace().getWorkspaceSlug(),
                        trial)
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + account))
                .exchange();
    }

    /**
     * An admin turns practices off while the review runs, and on again later. The review ends with that reason, and the
     * work does not count as reviewed: the next event reviews it, and so does the next request, also while the item's
     * cooldown would hold back another one.
     */
    @ParameterizedTest
    @EnumSource(Asked.class)
    void shouldReviewTheSameWorkAgainWhenPracticesWereOffDuringItsReviewAndAreOnAgain(Asked next) {
        var work = work(IdentityProviderType.GITHUB);
        long workspace = work.workspace().getId();
        var practice = practice(work.workspace(), Reads.THE_WORK);
        jdbc.update("UPDATE workspace SET practice_cooldown_minutes = 60 WHERE id = ?", workspace);
        jdbc.update(
                "UPDATE account SET ai_choice = 'CLOUD', ai_choice_at = now() WHERE id = ?",
                accountId(work.developer()));
        sandbox.prepare(() -> jdbc.update("UPDATE workspace SET practices_enabled = false WHERE id = ?", workspace));

        UUID stopped = requested(work, practice);
        runtime.settle(stopped);

        assertThat(reviewRow(stopped))
                .containsEntry("status", "CANCELLED")
                .containsEntry("stop_reason", "PRACTICES_DISABLED");
        assertThat(membership(stopped, practice))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "NOT_RUN");
        assertThat(practicesWithResults(work, stopped)).isEmpty();

        jdbc.update("UPDATE workspace SET practices_enabled = true WHERE id = ?", workspace);
        sandbox.prepare(() -> {});
        assertThat(requestPolicy.refusal(
                        WorkspacePortFixtures.reviewWorkspace(
                                workspaces.findById(workspace).orElseThrow()),
                        work.item().itemId(),
                        accountId(work.developer())))
                .as("a review that practices off ended starts no cooldown")
                .isEmpty();
        UUID again = next == Asked.BY_EVENT
                ? opened(work.workspace(), work.item(), work.pull(), IdentityProviderType.GITHUB, work.developer())
                : requested(work, practice);
        runtime.settle(again);

        assertThat(reviewRow(again)).containsEntry("status", "COMPLETE").containsEntry("stop_reason", null);
        assertThat(membership(again, practice)).containsEntry("state", "JUDGED");
        assertThat(practicesWithResults(work, again)).containsExactly(practice.getId());
    }

    private Map<String, @Nullable Object> reviewRow(UUID reviewId) {
        return jdbc.queryForMap("SELECT status, stop_reason FROM review WHERE id = ?", reviewId);
    }

    private Map<String, @Nullable Object> membership(UUID reviewId, Practice practice) {
        return jdbc.queryForMap(
                "SELECT state, reason FROM review_item WHERE review_id = ? AND practice_id = ?",
                reviewId,
                practice.getId());
    }

    private long runs(Work work) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM agent_run WHERE workspace_id = ?",
                Long.class,
                work.workspace().getId()));
    }

    /** A practice that requires the whole discussion, on work whose mirror has not read it whole. */
    private Practice wholeDiscussion(Work work) {
        discussionReadWhole(work, false);
        return wholeDiscussion(work, "reads-the-whole-discussion");
    }

    private Practice wholeDiscussion(Work work, String slug) {
        return practice(
                work.workspace(),
                slug,
                AboutRole.AUTHOR,
                List.of(
                        read("scm.pull-request.core"),
                        new PracticeReadSource(new SourceKind("scm.general-review-comments"), ReadNeed.COMPLETE)));
    }

    private void discussionReadWhole(Work work, boolean whole) {
        jdbc.update(
                "UPDATE issue SET discussion_read_whole = ? WHERE id = ?",
                whole,
                work.pull().getId());
    }

    /** The crashed attempt's lease expires, and the reaper queues its run again, due at once. */
    private void expireLease(String runId) {
        jdbc.update(
                "UPDATE agent_run SET leased_until = clock_timestamp() - interval '1 second' WHERE id = ?::uuid",
                runId);
        AgentRunsFixtures.reaperOf(beans, UUID.fromString(runId)).reap();
        endBackoff(runId);
    }

    /** The wait before the retry of a queued run is over. */
    private void endBackoff(String runId) {
        jdbc.update(
                "UPDATE agent_run SET available_at = clock_timestamp() - interval '1 second'"
                        + " WHERE id = ?::uuid AND state = 'QUEUED'",
                runId);
    }

    /**
     * The attempt after the crash sealed the staged results without a sandbox and handed them on: its review run ended
     * handed off, and the run that composed their feedback ended. No practice started again.
     */
    private void assertComposedWithoutMeasurement(UUID reviewId, Work work) {
        assertThat(jdbc.queryForList(
                        "SELECT kind || '/' || state || '/' || coalesce(stop_reason, '') FROM agent_run"
                                + " WHERE workspace_id = ? ORDER BY created_at",
                        String.class,
                        work.workspace().getId()))
                .as(sandbox.calls.toString())
                .containsExactly("REVIEW/ENDED/HANDED_OFF", "REVIEW_COMPOSE/ENDED/COMPLETED");
        assertThat(sandbox.calls)
                .as("the attempt after the crash stops at its preparation")
                .anySatisfy(
                        call -> assertThat(call.path() + " " + call.status()).isEqualTo("context 409"))
                .noneSatisfy(call -> assertThat(call.path()).isEqualTo("admit-results"))
                .filteredOn(call -> call.path().equals("start-practice"))
                .hasSize(1);
        assertThat(jdbc.queryForList("SELECT outcome FROM result WHERE review_id = ?", String.class, reviewId))
                .containsExactly("MET");
        assertThat(jdbc.queryForMap(
                        "SELECT j.status AS job, j.error_message, r.attempt AS spent FROM review_job j"
                                + " JOIN agent_run r ON r.workspace_id = j.workspace_id AND r.kind = 'REVIEW'"
                                + " WHERE j.review_id = ?",
                        reviewId))
                .as("the attempt after the crash spent no retry: only the crash did")
                .containsEntry("job", "COMPLETED")
                .containsEntry("error_message", null)
                .containsEntry("spent", 1);
    }

    private static PracticeReadSource read(String source) {
        return new PracticeReadSource(new SourceKind(source), ReadNeed.REQUIRED);
    }

    private Reviewed review(IdentityProviderType type, Asked asked, Between between) {
        return review(type, asked, between, Reads.THE_WORK);
    }

    /** A pull request by its developer, in a workspace that reviews it with the stub model. */
    private record Work(Workspace workspace, ItemRef item, PullRequest pull, User developer) {}

    private Work work(IdentityProviderType type) {
        var provider = type == IdentityProviderType.GITHUB ? ensureGitHubProvider() : ensureGitLabProvider();
        User persisted = persistUser("review-end-to-end-" + UUID.randomUUID());
        persisted.setProviderId(Objects.requireNonNull(provider.getId()));
        User developer = users.saveAndFlush(persisted);
        Workspace workspace = workspace(developer, provider);
        Repository repository = repository(workspace, provider);
        PullRequest pull = pullRequest(repository, developer);
        ItemRef holder = itemWriter.upsert(new ItemRegistration(
                workspace.getId(), new ItemKind("scm.repository"), repository.getId(), null, null));
        ItemRef item = itemWriter.upsert(new ItemRegistration(
                workspace.getId(), new ItemKind("scm.pull_request"), pull.getId(), holder.itemId(), null));
        return new Work(workspace, item, pull, developer);
    }

    private Reviewed review(IdentityProviderType type, Asked asked, Between between, Reads reads) {
        var work = work(type);
        Workspace workspace = work.workspace();
        ItemRef item = work.item();
        PullRequest pull = work.pull();
        User developer = work.developer();
        Practice practice = practice(workspace, reads);
        if (reads == Reads.THE_WORK_ON_CONTRACT_3_0_0) pin(practice.getId(), "3.0.0");
        sandbox.prepare(() -> {
            switch (between) {
                case NOTHING -> {}
                case A_COMMIT_IS_PUSHED ->
                    jdbc.update("UPDATE issue SET head_ref_oid=? WHERE id=?", "c".repeat(40), pull.getId());
            }
        });
        int providerRequests = runtime.modelRequests();

        UUID reviewId =
                asked == Asked.BY_EVENT ? opened(workspace, item, pull, type, developer) : requested(work, practice);
        runtime.settle(reviewId);
        return new Reviewed(
                jdbc.queryForMap("SELECT status, stop_reason FROM review WHERE id = ?", reviewId),
                jdbc.queryForMap(
                        "SELECT status, reason, level FROM review_practice WHERE review_id = ? AND practice_id = ?",
                        reviewId,
                        practice.getId()),
                jdbc.queryForList(
                        "SELECT outcome FROM result WHERE review_id = ? AND practice_id = ?",
                        String.class,
                        reviewId,
                        practice.getId()),
                List.copyOf(freshness
                        .currentness(
                                workspace.getId(),
                                jdbc.query(
                                        "SELECT id FROM result WHERE review_id = ? AND practice_id = ? AND ended_at IS NULL",
                                        (row, index) -> new ResultFreshness.Claim(
                                                row.getObject("id", UUID.class),
                                                workspace.getId(),
                                                reviewId,
                                                practice.getId(),
                                                item.itemId(),
                                                null),
                                        reviewId,
                                        practice.getId()))
                        .values()),
                runtime.modelRequests() - providerRequests,
                sandbox.calls.toString());
    }

    private UUID requested(Work work, Practice... practices) {
        return requestedBy(work.developer(), work, practices);
    }

    private UUID requestedBy(User requester, Work work, Practice... practices) {
        var pinned = itemSources.stream()
                .filter(source -> source.supports(work.item()))
                .findFirst()
                .orElseThrow()
                .pin(work.item(), null);
        return reviews.request(new ReviewRequest(
                work.workspace().getId(),
                work.item().itemId(),
                ReviewKind.ITEM,
                pinned.version(),
                ReviewOrigin.REQUEST,
                null,
                accountId(requester),
                null,
                null,
                null,
                null,
                Arrays.stream(practices).map(Practice::getId).toList(),
                false,
                Set.of(),
                Set.of(),
                null,
                null,
                null,
                null,
                null,
                null,
                null));
    }

    /**
     * The provider reports the pull request as opened. Its occasion keeps the work as the webhook stored it, and the
     * occasion's review follows at once: the test profile has no quiet window.
     */
    private UUID opened(Workspace workspace, ItemRef item, PullRequest pull, IdentityProviderType type, User author) {
        var context = new EventContext(
                UUID.randomUUID(),
                Instant.now(),
                workspace.getId(),
                null,
                DataSource.WEBHOOK,
                "opened",
                UUID.randomUUID().toString(),
                type,
                author.getId());
        transactions.executeWithoutResult(ignored -> publisher.publishEvent(
                new ScmDomainEvent.PullRequestCreated(ScmEventPayload.PullRequestData.from(pull), context)));
        try {
            return await().atMost(Duration.ofSeconds(30))
                    .until(
                            () -> jdbc
                                    .queryForList(
                                            "SELECT r.id FROM review r JOIN item_event e ON e.workspace_id=r.workspace_id"
                                                    + " AND e.id=r.event_id"
                                                    + " WHERE r.workspace_id=? AND r.item_id=?"
                                                    + " AND e.evidence->'record' IS NOT NULL",
                                            UUID.class,
                                            workspace.getId(),
                                            item.itemId())
                                    .stream()
                                    .findFirst()
                                    .orElse(null),
                            reviewId -> reviewId != null);
        } catch (ConditionTimeoutException timeout) {
            throw new AssertionError(
                    "The occasion did not start a review: "
                            + jdbc.queryForList(
                                    "SELECT name, state, reason, evidence->>'unretained' AS unretained FROM item_event"
                                            + " WHERE workspace_id=? AND item_id=?",
                                    workspace.getId(),
                                    item.itemId()),
                    timeout);
        }
    }

    private Workspace workspace(User developer, IdentityProvider provider) {
        String slug = "review-end-to-end-" + System.nanoTime();
        Workspace workspace = createWorkspace(
                slug, "Review end to end", slug + "-org", AccountType.ORG, persistUser(slug + "-owner"));
        workspace.getFeatures().setPracticesEnabled(true);
        workspace = workspaces.saveAndFlush(workspace);
        ensureAdminMembership(workspace);
        ensureMembership(workspace, developer, Membership.WorkspaceRole.MEMBER);
        connectActivitySource(workspace, provider);
        runtime.bindReviewModel(workspace);
        return workspace;
    }

    private Repository repository(Workspace workspace, IdentityProvider provider) {
        var repository = new Repository();
        repository.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName("quiet");
        repository.setNameWithOwner(workspace.getAccountLogin() + "/quiet");
        repository.setHtmlUrl(provider.getServerUrl() + "/" + workspace.getAccountLogin() + "/quiet");
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository = repositories.saveAndFlush(repository);
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspace, repository.getNameWithOwner(), repository.getNativeId()));
        return repository;
    }

    private PullRequest pullRequest(Repository repository, User author) {
        var issue = new Issue();
        issue.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        issue.setProviderId(repository.getProviderId());
        issue.setRepository(repository);
        issue.setNumber(31);
        issue.setTitle("A linked issue");
        issue.setBody("What the change resolves.");
        issue.setState(Issue.State.OPEN);
        issue.setAuthor(author);
        issue.setHtmlUrl(repository.getHtmlUrl() + "/issues/31");
        issue.setCreatedAt(Instant.parse("2026-10-01T09:00:00Z"));
        issue.setUpdatedAt(Instant.parse("2026-10-01T09:00:00Z"));
        issue = issues.saveAndFlush(issue);
        var pull = new PullRequest();
        pull.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        pull.setProviderId(repository.getProviderId());
        pull.setRepository(repository);
        pull.setNumber(32);
        pull.setTitle("A quiet change");
        pull.setBody("Nothing happens on this pull request after its review starts.");
        pull.setState(Issue.State.OPEN);
        pull.setAuthor(author);
        pull.setHtmlUrl(repository.getHtmlUrl() + "/pull/32");
        pull.setCreatedAt(Instant.parse("2026-10-01T10:00:00Z"));
        pull.setUpdatedAt(Instant.parse("2026-10-01T10:00:00Z"));
        pull.setHeadRefOid("e".repeat(40));
        pull.setBaseRefOid("f".repeat(40));
        pull.setHeadRefName("topic");
        pull.setBaseRefName("main");
        pull.replaceClosingIssues(Set.of(issue));
        pull = pulls.saveAndFlush(pull);
        remark(pull, author, "A general remark", "2026-10-01T11:00:00Z");
        return pull;
    }

    private void remark(PullRequest pull, User author, String body, String at) {
        jdbc.update(
                """
                INSERT INTO issue_comment(native_id,provider_id,issue_id,body,html_url,author_association,created_at,author_id)
                VALUES (?,?,?,?,?,'MEMBER',?,?)
                """,
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                pull.getProviderId(),
                pull.getId(),
                body,
                pull.getHtmlUrl() + "#" + UUID.randomUUID(),
                Timestamp.from(Instant.parse(at)),
                author.getId());
    }

    private Practice practice(Workspace workspace, Reads reads) {
        return practice(
                workspace,
                PRACTICE_SLUG,
                AboutRole.AUTHOR,
                reads == Reads.NOT_THE_RECORD
                        ? List.of(
                                new PracticeReadSource(
                                        new SourceKind("scm.general-review-comments"), ReadNeed.REQUIRED),
                                new PracticeReadSource(new SourceKind("scm.pull-request.diff"), ReadNeed.OPTIONAL),
                                new PracticeReadSource(new SourceKind("scm.repository.tree"), ReadNeed.OPTIONAL))
                        : List.of(
                                new PracticeReadSource(new SourceKind("scm.pull-request.core"), ReadNeed.REQUIRED),
                                new PracticeReadSource(
                                        new SourceKind("scm.general-review-comments"), ReadNeed.OPTIONAL),
                                new PracticeReadSource(new SourceKind("scm.review-threads"), ReadNeed.OPTIONAL),
                                new PracticeReadSource(new SourceKind("scm.linked-work-items"), ReadNeed.OPTIONAL),
                                new PracticeReadSource(PullRequestChecksRecord.KIND, ReadNeed.OPTIONAL)));
    }

    private Practice practice(
            Workspace workspace, String slug, @Nullable AboutRole about, List<PracticeReadSource> reads) {
        return practice(workspace, slug, about, reads, null);
    }

    private Practice practice(
            Workspace workspace,
            String slug,
            @Nullable AboutRole about,
            List<PracticeReadSource> reads,
            @Nullable AppliesWhen appliesWhen) {
        var kind = new ItemKind("scm.pull_request");
        var base = DefinitionTestFixtures.definition(
                kind, "States its change", "# The title states the change\n\nThe title names what changes.", null);
        var definition = new PracticeDefinition(
                base.name(),
                base.reviewOn(),
                appliesWhen,
                about,
                new PracticeReads(ClasspathSourceCatalogRegistry.CURRENT_VERSION.value(), reads),
                base.reviewedBy(),
                base.criteria(),
                base.script(),
                base.scan(),
                base.lineNotes(),
                base.guidance(),
                null);
        Practice practice = practiceVersions.create(
                new PracticeVersionService.NewPractice(workspace.getId(), slug, kind, definition, null, 0, null));
        practice.setFeedbackMode(FeedbackMode.OFF);
        return practices.saveAndFlush(practice);
    }
}
