package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelPin;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorCallFixtures;
import de.tum.cit.aet.hephaestus.mentor.board.BoardFeedbackStore;
import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackQueryRepository;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.review.board.BoardFeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.review.board.BoardFeedbackPacket;
import de.tum.cit.aet.hephaestus.mentor.review.board.BoardFeedbackReply;
import de.tum.cit.aet.hephaestus.mentor.review.board.BoardReadPayload;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorDispatchFence;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardReviewUse;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKeyLock;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedBoardReviewHandoff;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.reviews.spi.StoppedPractices;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * The commit of board feedback over a sealed board review with one result. A review that answered records the board
 * feedback as delivered, the request's codes and the feedback. An attempt whose basis changed ends withheld and writes
 * no feedback. The board review is written with SQL as a copy of a personal one.
 */
class BoardFeedbackCommitIntegrationTest extends BaseIntegrationTest {
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final String BODY = "The route still has no fallback.";

    @Autowired
    private MentorBoardAttemptRepository attemptRows;

    @Autowired
    private MentorBoardOwnerRepository boardOwners;

    @Autowired
    private MentorReviewSealedIntake intake;

    @Autowired
    private MentorReviewIntakePass intakePass;

    @Autowired
    private MentorCallSourceRepository callSourceRows;

    @Autowired
    private MentorReviewRepository reviewRows;

    @Autowired
    private BoardFeedbackCommit sealCommit;

    @Autowired
    private MentorAttemptBasisRecorder basisRecorder;

    @Autowired
    private ReviewAuthority authority;

    @Autowired
    private BoardReviewEndings endings;

    @Autowired
    private WorkspaceLocks workspaceLocks;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private ReviewKeyLock reviewKeys;

    @Autowired
    private BoardReviewUse sharedWorkAi;

    @Autowired
    private OnWorkFeedback onWork;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private SealedReviewReads reads;

    @Autowired
    private StoppedPractices stopped;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private BoardStorageData submitted;

    @Autowired
    private FeedbackQueryRepository feedbackQueries;

    @Autowired
    private PersonDataService personData;

    /** The application's own connection, which joins the transaction of the commit. */
    @Autowired
    private JdbcTemplate app;

    /** Runs inside the commit, after its basis check, right before the feedback is written. */
    private Runnable beforePost = () -> {};

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private final ObjectMapper mapper = new ObjectMapper();

    private ReviewIntegrationData.Scenario scenario;
    private long student;
    private Result base;
    private long workspace;
    private ReviewScope.Board board;
    private UUID version;
    private long item;
    private UUID review;
    private UUID result;
    private MentorBoardAttempts attempts;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        workspace = Objects.requireNonNull(scenario.workspace().getId());
        // The commit holds each member's write fence, which admits only an account with a linked identity.
        student = MentorReviewFixture.linkedAccount(accounts, identities, providers);
        owner.update(
                "UPDATE account SET status = 'ACTIVE', ai_choice = 'CLOUD', ai_choice_at = now() WHERE id = ?",
                student);
        memberships.createMembership(scenario.workspace(), student, WorkspaceRole.MEMBER);
        submitted.takesBoardReviews(scenario.workspace(), true);
        board = new ReviewScope.Board(workspace, BoardRows.board(workspace));
        version = submitted.version(scenario.workspace(), board.boardId(), student);
        item = submitted.item(scenario.workspace(), board.boardId());
        Instant sealedAt = Instant.now().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS);
        base = data.result(scenario, ResultOutcome.DOES_NOT_APPLY, sealedAt, sealedAt, version.toString());
        review = boardReview(base, sealedAt, true);
        result = resultWithProblem(base, review);
        admitSealedReview();
        var modelRoutes = mock(RunModelRoutes.class);
        var models = mock(RunModelAdmission.class);
        var target = new ModelTarget(UsageFundingSource.WORKSPACE, 12L, 11L, workspace);
        var cloud = new ModelRoute(workspace, 1L, UsageFundingSource.WORKSPACE, DataHandlingTier.CLOUD, target);
        when(modelRoutes.route(workspace, RunModelUse.PRACTICE_REVIEW, null)).thenReturn(Optional.of(cloud));
        when(modelRoutes.isSharedWorkModel(workspace, target)).thenReturn(true);
        when(models.pinIfAvailable(cloud))
                .thenReturn(Optional.of(new ModelPin("openai-completions", "model", null, null, null)));
        var routes = MentorCallFixtures.reviewRoutes(modelRoutes, models, sharedWorkAi);
        var rules = new ReviewKindRules(reviewRows, authority, routes, onWork, sealCommit) {
            @Override
            public void committed(
                    MentorRequest request, MentorAttempt attempt, Outcome outcome, MentorRequest.State state) {
                beforePost.run();
                super.committed(request, attempt, outcome, state);
            }
        };
        attempts = new MentorBoardAttempts(
                attemptRows,
                boardOwners,
                workspaceLocks,
                copies,
                owners,
                endings,
                reviewKeys,
                sharedWorkAi,
                List.of(rules),
                basisRecorder);
    }

    @Test
    void shouldCountAnEventThatOpenedARequestAndLogItWithIdsOnly() {
        UUID job = owner.queryForObject(
                "SELECT job_id FROM mentor_event WHERE workspace_id = ? AND review_id = ?",
                UUID.class,
                workspace,
                review);
        double before = taken("opened", "none");

        try (var logs = new LogCapture(MentorReviewSignals.class)) {
            assertThat(intakePass.admit(board, 10)).isOne();

            var events = logs.events("mentoring.review.event.taken");
            assertThat(events).hasSize(1);
            assertThat(events.getFirst())
                    .containsEntry("workspace.id", Long.toString(workspace))
                    .containsEntry("review.id", review.toString())
                    .containsEntry("job.id", Objects.requireNonNull(job).toString())
                    .containsEntry("mentor.event.disposition", "opened")
                    .containsEntry("mentor.event.reason", "none")
                    .hasSize(6);
        }

        assertThat(taken("opened", "none") - before).isEqualTo(1);
    }

    @Test
    void shouldCountAnEventThatTheIntakeRecordedByItsReason() {
        owner.update("UPDATE review_job SET admission_digest = 'different' WHERE workspace_id = ?", workspace);
        double before = taken("recorded", "event_mismatch");
        double opened = taken("opened", "none");

        assertThat(intakePass.admit(board, 10)).isOne();

        assertThat(taken("recorded", "event_mismatch") - before).isEqualTo(1);
        assertThat(taken("opened", "none")).as("no request opened").isEqualTo(opened);
    }

    @Autowired
    private MeterRegistry registry;

    private double taken(String disposition, String reason) {
        return registry.counter(MentorMetrics.REVIEW_EVENT, "disposition", disposition, "reason", reason)
                .count();
    }

    @Test
    void shouldLeaveAReviewPendingWhileAPurgeHoldsTheWorkspace() {
        owner.execute((ConnectionCallback<Integer>) connection -> {
            connection.setAutoCommit(false);
            try (var hold = connection.prepareStatement("SELECT id FROM workspace WHERE id = ? FOR NO KEY UPDATE")) {
                hold.setLong(1, workspace);
                hold.executeQuery().close();
                assertThat(intakePass.admit(board, 10)).isZero();
                assertThat(event()).containsExactly("PENDING:null");
                assertThat(attemptsOfTheBoard()).isEmpty();
            } finally {
                connection.rollback();
                connection.setAutoCommit(true);
            }
            return 0;
        });
        takeUp();
        assertThat(event()).containsExactly("OPENED:null");
    }

    /**
     * A sealed board review reaches a claim through the seal's intake and the intake pass alone: one open request, one
     * queued background attempt and the board's ordering row, which the claim locks. A second pass writes nothing.
     */
    @Test
    void shouldOpenOneRequestAndAttemptThatAClaimTakesForASealedBoardReview() {
        assertThat(boardOwners()).isZero();
        assertThat(attempts.boards(null, 10)).containsExactly(board);

        takeUp();
        assertThat(intakePass.admit(board, 10)).isZero();

        assertThat(row("mentor_request", request()))
                .containsEntry("board_id", board.boardId())
                .containsEntry("review_id", review)
                .containsEntry("kind", "REVIEW")
                .containsEntry("state", "OPEN");
        assertThat(attemptsOfTheBoard()).containsExactly("QUEUED:BACKGROUND");
        assertThat(boardOwners()).isOne();
        assertThat(event()).containsExactly("OPENED:null");
        assertThat(claim())
                .singleElement()
                .extracting(BoardAttemptLease::requestId)
                .isEqualTo(request());
        assertThat(attemptsOfTheBoard()).containsExactly("LEASED:BACKGROUND");
    }

    /**
     * An event whose job holds another admission, and one that reaches the pass too late, get no request: the event and
     * the board's feedback record say why, and nothing says anything about the work.
     */
    @ParameterizedTest
    @CsvSource({
        "UPDATE mentor_event SET occurred_at = now() - make_interval(hours => 3) WHERE workspace_id = ?, EXPIRED",
        "UPDATE review_job SET admission_digest = 'another admission' WHERE workspace_id = ?, EVENT_MISMATCH"
    })
    void shouldRecordWhyAndOpenNothingForAReviewThatTheBoardMayNotHave(String change, String reason) {
        owner.update(change, workspace);

        assertThat(intakePass.admit(board, 10)).isEqualTo(1);

        assertThat(event()).containsExactly("RECORDED:" + reason);
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_request WHERE board_id = ?", Integer.class, board.boardId()))
                .isZero();
        assertThat(attemptsOfTheBoard()).isEmpty();
        assertThat(feedback()).containsExactly("SILENT:" + reason);
        assertThat(written()).isEmpty();
        assertThat(attempts.boards(null, 10)).isEmpty();
    }

    /** The workspace's setting decides at the claim, so one that is off only while the pass runs loses no request. */
    @Test
    void shouldOpenTheRequestWhileBoardReviewsAreOffAndLeaveTheRuleToTheClaim() {
        owner.update("UPDATE workspace SET board_reviews_enabled = false WHERE id = ?", workspace);

        takeUp();

        assertThat(event()).containsExactly("OPENED:null");
        assertThat(attemptsOfTheBoard()).containsExactly("QUEUED:BACKGROUND");
        assertThat(feedback()).isEmpty();
        assertThat(written()).isEmpty();

        submitted.takesBoardReviews(scenario.workspace(), true);

        assertThat(claim())
                .singleElement()
                .extracting(BoardAttemptLease::requestId)
                .isEqualTo(request());
    }

    @ParameterizedTest
    @CsvSource({"FAILED, EXECUTION_FAILED", "CANCELLED, CANCELLED_BY_ADMIN"})
    void shouldEndAnUnfinishedBoardReviewBeforeRoutingAModelCall(String status, String reason) {
        takeUp(status, reason);
        var lease = claim().getFirst();

        assertThat(prepare(lease))
                .isEqualTo(new PrepareResult.Refused(
                        MentorAttempt.EndReason.REVIEW_NOT_COMPLETED, MentorRequest.State.FAILED));
        assertThat(row("mentor_request", request()))
                .containsEntry("state", "FAILED")
                .containsEntry("end_reason", "REVIEW_NOT_COMPLETED");
        assertThat(attemptsOfTheBoard()).containsExactly("ENDED:BACKGROUND");
        assertThat(feedback()).containsExactly("SILENT:REVIEW_NOT_COMPLETED");
        assertThat(written()).isEmpty();
    }

    @Test
    void shouldWriteTheFeedbackForAPartialReview() {
        takeUp("PARTIAL", "EXECUTION_INCOMPLETE");
        assertThat(commit(prepareClaim(), sealPost()))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
        assertThat(written()).containsExactly(BODY);
        assertThat(feedback()).containsExactly("FEEDBACK:null");
    }

    /** A rule that is still off at the claim ends the opened request with its reason, once. */
    @Test
    void shouldEndTheOpenedRequestWhenBoardReviewsAreStillOffAtTheClaim() {
        owner.update("UPDATE workspace SET board_reviews_enabled = false WHERE id = ?", workspace);
        takeUp();

        assertThat(claim()).isEmpty();
        assertThat(claim()).isEmpty();

        assertThat(row("mentor_request", request()))
                .containsEntry("state", "FAILED")
                .containsEntry("end_reason", "BOARD_REVIEWS_OFF")
                .containsEntry("post_outcome", "NOT_RUN");
        assertThat(attemptsOfTheBoard()).containsExactly("ENDED:BACKGROUND");
        assertThat(feedback()).containsExactly("SILENT:BOARD_REVIEWS_OFF");
        assertThat(written()).isEmpty();
    }

    private int boardOwners() {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT count(*) FROM mentor_board_owner WHERE workspace_id = ? AND board_id = ?",
                Integer.class,
                workspace,
                board.boardId()));
    }

    private List<@Nullable String> attemptsOfTheBoard() {
        return owner.queryForList(
                "SELECT state || ':' || work_class FROM mentor_attempt WHERE board_id = ?",
                String.class,
                board.boardId());
    }

    private List<@Nullable String> event() {
        return owner.queryForList(
                "SELECT disposition || ':' || coalesce(reason, 'null') FROM mentor_event WHERE board_id = ?",
                String.class,
                board.boardId());
    }

    /** The review answered, so the board feedback is delivered with its codes and written. */
    @Test
    void shouldDeliverTheFeedbackWithItsCodes() {
        BoardAttemptLease lease = prepared();

        assertThat(commit(lease, sealPost()))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));

        assertThat(row("mentor_request", request()))
                .containsEntry("state", "ANSWERED")
                .containsEntry("end_reason", "REVIEWED")
                .containsEntry("post_outcome", "WRITTEN")
                .containsEntry("advice_outcome", "NOT_RUN");
        assertThat(feedback()).containsExactly("FEEDBACK:null");
        assertThat(written()).containsExactly(BODY);
    }

    /**
     * A row that the feedback rests on goes after the commit checked its basis. The write checks every source, so the
     * whole commit rolls back and says why. Committed again with a changed basis, the board gets no feedback.
     */
    @Test
    void shouldEndWithAChangedBasisWhenASourceGoesAfterTheBasisCheck() {
        BoardAttemptLease lease = prepared();
        var post = sealPost();
        beforePost = () -> app.update("DELETE FROM result WHERE id = ? AND workspace_id = ?", result, workspace);

        assertThatThrownBy(() -> commit(lease, post)).isInstanceOf(BoardFeedbackStore.SourceGone.class);
        beforePost = () -> {};

        assertThat(written()).isEmpty();
        assertThat(owner.queryForObject("SELECT count(*) FROM result WHERE id = ?", Integer.class, result))
                .isOne();
        assertThat(commit(lease, new Outcome.Failed(Refusal.BASIS_CHANGED)))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.BASIS_CHANGED, MentorRequest.State.FAILED));
        assertThat(row("mentor_request", request()))
                .containsEntry("end_reason", "BASIS_CHANGED")
                .containsEntry("post_outcome", "NOT_RUN");
        assertThat(feedback()).containsExactly("SILENT:BASIS_CHANGED");
        assertThat(written()).isEmpty();
    }

    /**
     * A board's call leaves only while its lease holds the attempt on the call's model, the board may still have the
     * review answered, and its read is recorded.
     */
    @Test
    void shouldSendABoardsCallOnlyWhileItsLeaseRouteAndAuthorityHold() {
        BoardAttemptLease lease = prepared();
        var sent = new AtomicInteger();
        assertThat(send(lease, 11L, sent)).as("nothing read yet").isEqualTo(MentorDispatchFence.Admission.ENDED);
        recordRead(lease);

        assertThat(send(lease, 11L, sent)).isEqualTo(MentorDispatchFence.Admission.SENT);
        assertThat(send(lease, 99L, sent)).as("another model").isEqualTo(MentorDispatchFence.Admission.ENDED);
        assertThat(fence().send(
                                lease.attemptId(),
                                lease.leaseEpoch(),
                                FrozenRoute.workspace(workspace, ModelCatalog.INSTANCE, 11L, 12L),
                                ReviewModelCalls.Session.BOARD,
                                sent::incrementAndGet))
                .as("the other catalog's model with the same ids")
                .isEqualTo(MentorDispatchFence.Admission.ENDED);
        assertThat(fence().send(
                                lease.attemptId(),
                                lease.leaseEpoch() + 1,
                                FrozenRoute.workspace(workspace, ModelCatalog.WORKSPACE, 11L, 12L),
                                ReviewModelCalls.Session.BOARD,
                                sent::incrementAndGet))
                .as("another epoch")
                .isEqualTo(MentorDispatchFence.Admission.ENDED);
        owner.update("UPDATE workspace SET board_reviews_enabled = false WHERE id = ?", workspace);
        assertThat(send(lease, 11L, sent))
                .as("board reviews turned off")
                .isEqualTo(MentorDispatchFence.Admission.ENDED);

        assertThat(sent).hasValue(1);
    }

    @ParameterizedTest
    @CsvSource({
        "NO_AI, false", "LEFT, false", "REJOINED, false",
        "NO_AI, true", "LEFT, true", "REJOINED, true"
    })
    void shouldStopTheMentorWhenTheBoardRequesterWithdraws(String withdrawal, boolean afterCall) {
        BoardAttemptLease lease = prepared();
        recordRead(lease);
        var calls = new AtomicInteger();
        if (afterCall) assertThat(send(lease, 11L, calls)).isEqualTo(MentorDispatchFence.Admission.SENT);
        var post = sealPost();
        if (withdrawal.equals("NO_AI")) {
            owner.update("UPDATE account SET ai_choice = 'NO_AI', ai_choice_at = now() WHERE id = ?", student);
        } else {
            owner.update(
                    "UPDATE membership SET left_at = now() WHERE workspace_id = ? AND account_id = ?",
                    workspace,
                    student);
            if (withdrawal.equals("REJOINED")) {
                owner.update(
                        "UPDATE membership SET left_at = NULL WHERE workspace_id = ? AND account_id = ?",
                        workspace,
                        student);
            }
        }
        if (!afterCall) assertThat(send(lease, 11L, calls)).isEqualTo(MentorDispatchFence.Admission.ENDED);
        assertThat(calls).hasValue(afterCall ? 1 : 0);
        assertThat(commit(lease, post)).isInstanceOf(CommitResult.Settled.class);
        assertThat(row("mentor_request", request()))
                .containsEntry("end_reason", withdrawal.equals("NO_AI") ? "CONSENT_CHANGED" : "AUTHORIZATION_CHANGED");
        assertThat(written()).isEmpty();
    }

    @Test
    void shouldSendAndStoreNothingOnCloudWhenTheRequesterSwitchesToInHouseOnly() {
        var lease = prepared();
        var post = recordRead(lease);
        owner.update("UPDATE account SET ai_choice = 'IN_HOUSE_ONLY', ai_choice_at = now() WHERE id = ?", student);
        var calls = new AtomicInteger();

        assertThat(send(lease, 11L, calls)).isEqualTo(MentorDispatchFence.Admission.ENDED);
        assertThat(calls).hasValue(0);
        assertThat(commit(lease, post)).isInstanceOf(CommitResult.Settled.class);
        assertThat(written()).isEmpty();
    }

    @Test
    void shouldRetryTheBoardCallWhenTheRequestersAccountIsLocked() throws Exception {
        BoardAttemptLease lease = prepared();
        recordRead(lease);
        var calls = new AtomicInteger();
        try (var connection = Objects.requireNonNull(owner.getDataSource()).getConnection();
                var statement = connection.prepareStatement("SELECT id FROM account WHERE id = ? FOR UPDATE")) {
            connection.setAutoCommit(false);
            statement.setLong(1, student);
            try (var locked = statement.executeQuery()) {
                assertThat(locked.next()).isTrue();
                assertThat(send(lease, 11L, calls)).isEqualTo(MentorDispatchFence.Admission.BUSY);
            } finally {
                connection.rollback();
            }
        }
        assertThat(calls).hasValue(0);
        assertThat(send(lease, 11L, calls)).isEqualTo(MentorDispatchFence.Admission.SENT);
    }

    /**
     * The read's transaction ends before the call, which may then wait for capacity. A person's erasure that froze a
     * result in between, or a version that ended, keeps the packet from the provider.
     */
    @Test
    void shouldSendNothingOnceARowThatTheReadRecordedIsNoLongerRead() {
        BoardAttemptLease lease = prepared();
        recordRead(lease);
        var sent = new AtomicInteger();
        UUID erasure = UUID.randomUUID();
        owner.update(
                "INSERT INTO person_data_request(id, state, created_at, expires_at, version, selections_json,"
                        + " counts_json, completed_json) VALUES (?, 'ERASING', now(), now() + interval '1 day', 0, ?,"
                        + " '{}', '{}')",
                erasure,
                "{\"result\":{\"rows\":[{\"columns\":{\"id\":\"" + result + "\",\"workspace_id\":\"" + workspace
                        + "\"}}]}}");

        assertThat(send(lease, 11L, sent)).as("an erasure").isEqualTo(MentorDispatchFence.Admission.ENDED);

        owner.update("DELETE FROM person_data_request WHERE id = ?", erasure);
        assertThat(send(lease, 11L, sent)).isEqualTo(MentorDispatchFence.Admission.SENT);
        submitted.expire(version);
        assertThat(send(lease, 11L, sent)).as("an ended version").isEqualTo(MentorDispatchFence.Admission.ENDED);

        assertThat(sent).hasValue(1);
    }

    /**
     * A later claim reads again and appends its edges. Its send rests on that read only, so a row that an earlier read
     * recorded and that has ended since does not end every later call.
     */
    @Test
    void shouldCheckOnlyTheLatestReadAtTheSend() {
        UUID earlierResult = earlierReview();
        BoardAttemptLease lease = prepared();
        recordRead(lease);
        var sent = new AtomicInteger();
        submitted.expire(Objects.requireNonNull(owner.queryForObject(
                "SELECT id FROM captured_version WHERE work_id = ? AND sequence_number = 2",
                UUID.class,
                board.boardId())));
        assertThat(send(lease, 11L, sent))
                .as("the earlier review ended")
                .isEqualTo(MentorDispatchFence.Admission.ENDED);

        assertThat(recordRead(lease).post().sources())
                .noneMatch(source -> source.id().equals(earlierResult));

        assertThat(send(lease, 11L, sent)).isEqualTo(MentorDispatchFence.Admission.SENT);
        assertThat(sent).hasValue(1);
    }

    /** Everybody who opens the board reads the feedback, so its call must hold nothing of who asked for it. */
    @Test
    void shouldGiveTheModelTheResultsAndNothingAboutTheMemberWhoAsked() {
        owner.update("UPDATE account SET display_name = 'Planted Name' WHERE id = ?", student);
        owner.update(
                "INSERT INTO personal_goal (account_id, goal_id, words, revision) VALUES (?, ?, 'Planted goal', 1)",
                student,
                UUID.randomUUID());
        var lease = prepared();

        String payload = Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> BoardReadPayload.of(
                        attempts,
                        reads,
                        (workspaceId, practices) -> practices.stream()
                                .collect(Collectors.toMap(
                                        Function.identity(), each -> FeedbackPlaces.of(FeedbackMode.AUTOMATIC))),
                        stopped,
                        lease)));

        assertThat(payload).contains("The route has no fallback").doesNotContainIgnoringCase("planted");
    }

    @Test
    void shouldKeepABoardResultFromTheMentorsReadForTheMemberWhoAsked() {
        assertThat(currentResultsAbout(null)).isEmpty();
        assertThat(currentResultsAbout(student))
                .as("a control: the same result, if it named the member")
                .containsExactly(result);
    }

    /** What the Mentor reads for the member while the result is current and names {@code person}. */
    private List<UUID> currentResultsAbout(@Nullable Long person) {
        // A result never changes the person that it names, so the guards refuse this fixture write.
        app.execute("SET LOCAL session_replication_role = replica;"
                + " UPDATE result SET ended_at = NULL, end_reason = NULL, person_account_id = " + person
                + " WHERE id = '" + result + "'; SET LOCAL session_replication_role = origin");
        long practice = Objects.requireNonNull(scenario.practice().getId());
        return feedbackQueries
                .findPageSupport(workspace, student, practice, Instant.EPOCH, ResultMarkKind.INCORRECT)
                .stream()
                .map(Result::getId)
                .toList();
    }

    private MentorReviewDispatch fence() {
        return new MentorReviewDispatch(callSourceRows, new TransactionTemplate(transactions), attempts);
    }

    private MentorDispatchFence.Admission send(BoardAttemptLease lease, long model, AtomicInteger sent) {
        return fence().send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(workspace, ModelCatalog.WORKSPACE, model, 12L),
                        ReviewModelCalls.Session.BOARD,
                        sent::incrementAndGet);
    }

    /** Records what a read of the review finds as the attempt's basis, under the read's locks. */
    private Outcome.BoardReviewed recordRead(BoardAttemptLease lease) {
        var read = sealPost();
        var edges = packet(Set.of()).sources().stream()
                .map(source -> new BasisEdge(source.kind(), source.id().toString(), source.revision(), source.at()))
                .toList();
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            assertThat(attempts.holdForRead(lease, List.of(review))).isInstanceOf(BoardReadHold.Held.class);
            assertThat(attempts.recordBasis(lease, edges)).isTrue();
        });
        return read;
    }

    /** The version expired before the commit, so the attempt ends withheld and nothing is written. */
    @Test
    void shouldWithholdWhenTheBasisChangedBeforeTheCommit() {
        BoardAttemptLease lease = prepared();
        var post = sealPost();
        submitted.expire(version);

        assertThat(commit(lease, post))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.BASIS_CHANGED, MentorRequest.State.FAILED));

        assertThat(row("mentor_request", request()))
                .containsEntry("end_reason", "BASIS_CHANGED")
                .containsEntry("post_outcome", "NOT_RUN");
        assertThat(feedback()).containsExactly("SILENT:BASIS_CHANGED");
        assertThat(written()).isEmpty();
    }

    /**
     * When the budget drops the earlier review's result, the earlier review goes with it and its version. The store
     * requires every row that the feedback rests on, so the feedback commits.
     */
    @Test
    void shouldCommitFeedbackWhoseEarlierReviewTheBudgetDropped() {
        UUID earlierResult = earlierReview();
        BoardAttemptLease lease = prepared();

        var post = sealPost(Set.of(earlierResult));

        assertThat(post.post().reviews()).containsExactly(review);
        assertThat(post.post().sources()).noneMatch(source -> source.id().equals(earlierResult));
        assertThat(commit(lease, post))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
        assertThat(written()).containsExactly(BODY);
    }

    /**
     * Feedback that rests on the earlier review commits, and goes when a row that it rests on goes, also one that it does
     * not cite. The record that it was delivered stays.
     */
    @Test
    void shouldEraseBoardFeedbackThatUsedAPersonsWorkWithoutCitingIt() {
        long earlierAuthor = MentorReviewFixture.linkedAccount(accounts, identities, providers);
        owner.update(
                "UPDATE account SET status = 'ACTIVE', ai_choice = 'CLOUD', ai_choice_at = now() WHERE id = ?",
                earlierAuthor);
        memberships.createMembership(scenario.workspace(), earlierAuthor, WorkspaceRole.MEMBER);
        UUID earlierResult = earlierReview(earlierAuthor);
        BoardAttemptLease lease = prepared();
        var post = sealPost(Set.of());
        assertThat(post.post().sources()).anyMatch(source -> source.id().equals(earlierResult) && !source.cited());
        assertThat(commit(lease, post))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
        assertThat(written()).containsExactly(BODY);

        personData.eraseForAccount(earlierAuthor);

        assertThat(written()).isEmpty();
        assertThat(feedback()).containsExactly("FEEDBACK:null");
    }

    /** An earlier review of the same board, on its own version and sealed before the current one. */
    private UUID earlierReview() {
        return earlierReview(student);
    }

    private UUID earlierReview(long author) {
        UUID earlierVersion = submitted.version(scenario.workspace(), board.boardId(), author, "Cup return, first try");
        owner.update(
                "UPDATE result SET ended_at = recorded_at, end_reason = 'REPLACED' WHERE id = ? AND workspace_id = ?"
                        + " AND ended_at IS NULL",
                base.getId(),
                workspace);
        Instant sealedAt = Instant.now().minus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS);
        Result earlierBase =
                data.result(scenario, ResultOutcome.DOES_NOT_APPLY, sealedAt, sealedAt, earlierVersion.toString());
        UUID earlier = boardReview(earlierBase, sealedAt, false);
        UUID earlierResult = resultWithProblem(earlierBase, earlier);
        assertThat(reads.previousForBoard(workspace, board.boardId(), review))
                .map(SealedReviewReads.PreviousBoardReview::reviewId)
                .hasValue(earlier);
        return earlierResult;
    }

    /** The feedback as the handler commits it: the packet over the review's rows, citing its result. */
    private Outcome.BoardReviewed sealPost() {
        return sealPost(Set.of());
    }

    /** As above, as far as the call read it: the budget dropped the items of {@code dropped}. */
    private Outcome.BoardReviewed sealPost(Set<UUID> dropped) {
        var packet = packet(dropped);
        var reply = new BoardFeedbackReply.Accepted(BODY, List.of(result));
        var post = BoardFeedbackDraft.of(board, review, request(), packet, reply);
        return new Outcome.BoardReviewed(new ReviewDecision(ReviewOutcome.NOT_RUN, ReviewOutcome.WRITTEN), post);
    }

    /** The packet over the review's rows, as far as the call read it: the budget dropped the items of {@code dropped}. */
    private BoardFeedbackPacket packet(Set<UUID> dropped) {
        var rows = reads.forBoard(workspace, board.boardId(), review);
        assertThat(rows).extracting(row -> row.result().id()).containsExactly(result);
        Instant sealedAt = reads.sealedAt(workspace, board.boardId(), review).orElseThrow();
        var previous =
                reads.previousForBoard(workspace, board.boardId(), review).orElse(null);
        var built = BoardFeedbackPacket.of(
                mapper, new BoardFeedbackPacket.Input(workspace, board.boardId(), review, sealedAt, rows, previous));
        return built.read(new ContextPacket.Ready(
                "{}",
                built.items().stream()
                        .map(ContextPacket.Item::ref)
                        .filter(ref -> !dropped.contains(UUID.fromString(ref.id())))
                        .toList()));
    }

    /** One citation of the version's element, as the server admits it. */
    private static String citation(String versionId) {
        return """
                {"sourceKind":"design.work.elements","sourcePath":"context/board.json","path":"context/board.json",
                 "startLine":1,"endLine":1,"quote":"Stairs only","anchor":{"versionId":"%s","snapshotKey":"main",
                 "elementId":"%s","kind":"figma.sticky","labelAtCapture":"Sticky note"}}
                """.formatted(versionId, BoardStorageData.ELEMENT);
    }

    private BoardAttemptLease prepared() {
        takeUp();
        return prepareClaim();
    }

    private BoardAttemptLease prepareClaim() {
        var leases = claim();
        assertThat(leases).hasSize(1);
        var lease = leases.getFirst();
        assertThat(prepare(lease)).isInstanceOf(PrepareResult.Prepared.class);
        return lease;
    }

    private List<BoardAttemptLease> claim() {
        return Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> attempts.claim(board, WorkClass.BACKGROUND, 1, LEASE)));
    }

    private PrepareResult prepare(BoardAttemptLease lease) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> attempts.prepare(lease)));
    }

    private CommitResult commit(BoardAttemptLease lease, Outcome outcome) {
        return Objects.requireNonNull(
                new TransactionTemplate(transactions).execute(status -> attempts.commit(lease, outcome)));
    }

    /** A board review of the version that its sender asked for, copied from the scenario's personal review. */
    private UUID boardReview(Result base, Instant sealedAt, boolean running) {
        UUID id = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v) || jsonb_build_object(
                  'id', ?::text, 'event_id', NULL, 'request_key', NULL, 'request_digest', NULL, 'item_id', ?::bigint,
                  'item_kind', 'design.board', 'audience', 'BOARD', 'requested_by_id', ?::bigint,
                  'version_kind', 'SUBMITTED_VERSION', 'feedback_producer', 'BOARD', 'sealed_at', ?::timestamptz,
                  'status', CASE WHEN ? THEN 'RUNNING' ELSE 'COMPLETE' END,
                  'completed_at', CASE WHEN ? THEN NULL ELSE v.completed_at END))).*
                FROM review v WHERE v.id = ? AND v.workspace_id = ?
                """,
                id.toString(),
                item,
                student,
                Timestamp.from(sealedAt),
                running,
                running,
                base.getReviewId(),
                workspace);
        owner.update("""
                INSERT INTO review_practice SELECT (jsonb_populate_record(NULL::review_practice, to_jsonb(p)
                  || jsonb_build_object('review_id', ?::text))).*
                FROM review_practice p WHERE p.review_id = ? AND p.workspace_id = ?
                """, id.toString(), base.getReviewId(), workspace);
        owner.update("""
                INSERT INTO review_item SELECT (jsonb_populate_record(NULL::review_item, to_jsonb(m)
                  || jsonb_build_object('review_id', ?::text, 'item_id', ?::bigint, 'state', 'LISTED',
                    'result_id', NULL, 'job_id', NULL, 'staged_payload', NULL, 'staged_attempt', NULL))).*
                FROM review_item m WHERE m.review_id = ? AND m.workspace_id = ?
                """, id.toString(), item, base.getReviewId(), workspace);
        // The personal original ends, so the board's copy is the only current result of its practice and item.
        owner.update(
                "UPDATE result SET ended_at = recorded_at, end_reason = 'REPLACED' WHERE id = ? AND workspace_id = ?",
                base.getId(),
                workspace);
        return id;
    }

    /**
     * The board review's result: a copy of the base result on the board's item, {@code NOT_MET} with one problem, in one
     * statement because the database checks the problem count at the end of the statement.
     */
    private UUID resultWithProblem(Result base, UUID reviewId) {
        UUID id = UUID.randomUUID();
        String read = Objects.requireNonNull(base.getItemVersion());
        String citations = "[" + citation(read) + "]";
        owner.update("""
                WITH copied AS (INSERT INTO result SELECT (jsonb_populate_record(NULL::result, to_jsonb(r)
                  || jsonb_build_object('id', ?::text, 'review_id', ?::text, 'item_id', ?::bigint,
                    'person_account_id', NULL, 'outcome', 'NOT_MET', 'ended_at', r.recorded_at,
                    'end_reason', 'REPLACED', 'evidence', (r.evidence - 'inapplicability')
                      || jsonb_build_object('citations', ?::jsonb)))).*
                  FROM result r WHERE r.id = ? AND r.workspace_id = ? RETURNING id, workspace_id)
                INSERT INTO problem(id, workspace_id, result_id, position, severity, summary, explanation, citations,
                  basis, identity)
                SELECT gen_random_uuid(), workspace_id, id, 0, 'MINOR', 'The route has no fallback',
                  'The route has no fallback', ?::jsonb,
                  '{"type":"duty","criterionQuote":"Plan a fallback","event":0,"explanation":"The route has no fallback"}'::jsonb,
                  'key:route-fallback' FROM copied
                """, id.toString(), reviewId.toString(), item, citations, base.getId(), workspace, citations);
        return id;
    }

    /** The seal's intake of the board review, under the seal's copy fence. */
    private void admitSealedReview() {
        UUID job = new MentorReviewFixture(owner, student, workspace).job(review, MentorReviewFixture.DIGEST);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            copies.holdForCapture();
            assertThat(intake.admitBoard(new SealedBoardReviewHandoff.SealedBoardReview(
                            workspace, review, job, board.boardId(), MentorReviewFixture.DIGEST, Instant.now())))
                    .isInstanceOf(SealedBoardReviewHandoff.BoardAdmission.Admitted.class);
        });
    }

    /** The intake pass takes up the board's event and opens its request. */
    private void takeUp() {
        takeUp("COMPLETE", null);
    }

    private void takeUp(String status, @Nullable String reason) {
        owner.update(
                "UPDATE review SET status = ?, stop_reason = ?, completed_at = now() WHERE workspace_id = ? AND id = ?",
                status,
                reason,
                workspace,
                review);
        assertThat(intakePass.admit(board, 10)).isEqualTo(1);
    }

    private UUID request() {
        return Objects.requireNonNull(
                owner.queryForObject("SELECT id FROM mentor_request WHERE board_id = ?", UUID.class, board.boardId()));
    }

    private Map<String, @Nullable Object> row(String table, UUID id) {
        return owner.queryForMap("SELECT * FROM " + table + " WHERE id = ?", id);
    }

    private List<@Nullable String> feedback() {
        return owner.queryForList(
                "SELECT state || ':' || coalesce(reason, 'null') FROM review_feedback WHERE review_id = ?",
                String.class,
                review);
    }

    /** The text of the board feedback that is stored for the review. */
    private List<@Nullable String> written() {
        return owner.queryForList("SELECT body FROM board_feedback WHERE review_id = ?", String.class, review);
    }
}
