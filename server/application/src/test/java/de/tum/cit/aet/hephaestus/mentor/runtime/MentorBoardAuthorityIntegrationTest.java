package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewRouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKeyLock;
import de.tum.cit.aet.hephaestus.reviews.spi.SharedWorkAiCheck;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A board's review request is prepared, read and committed only while the board may have it answered: the workspace
 * takes board reviews, and the review is still the board producer's. No person's AI choice is read. Every refusal that
 * settles the request records the board's ending once. The runtime is built over the real beans with a route port of the
 * test's own, as the commit test does, so it shares the application context.
 */
class MentorBoardAuthorityIntegrationTest extends BaseIntegrationTest {
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final Outcome SILENT = new Outcome.Reviewed(new ReviewDecision(null, ReviewOutcome.NOT_ENABLED));

    @Autowired
    private BoardFeedbackCommit sealCommit;

    @Autowired
    private MentorAttemptBasisRecorder basisRecorder;

    @Autowired
    private MentorBoardAttemptRepository attemptRows;

    @Autowired
    private MentorReviewRepository reviewRows;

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
    private SharedWorkAiCheck sharedWorkAi;

    @Autowired
    private OnWorkFeedback onWork;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private MentorBoardOwnerRepository boardOwners;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private MentorReviewFixture seeds;
    private ReviewScope.Board board;
    private long item;
    private FrozenRoute route;
    private UUID review;
    private UUID request;
    private RouteAdmission admission;
    private int admissions;
    private MentorBoardAttempts attempts;

    @BeforeEach
    void setUp() {
        seeds = MentorReviewFixture.member(owner, workspaces, accounts, identities, providers);
        owner.update("UPDATE workspace SET board_reviews_enabled = true WHERE id = ?", seeds.workspace());
        long id = BoardRows.board(seeds.workspace());
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            owners.ofBoardJob(seeds.workspace(), id);
            var _ = boardOwners.upsert(seeds.workspace(), id);
        });
        board = new ReviewScope.Board(seeds.workspace(), id);
        item = Objects.requireNonNull(owner.queryForObject(
                "INSERT INTO item(workspace_id, kind, source_id, created_at) VALUES (?, 'design.board', ?, now())"
                        + " RETURNING id",
                Long.class,
                seeds.workspace(),
                id));
        route = FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L);
        admission = new RouteAdmission.Admitted(route);
        admissions = 0;
        ReviewRouteAdmission routes = new ReviewRouteAdmission() {
            @Override
            public RouteAdmission admitReview(ReviewScope scope, SealedReviewRef sealed) {
                admissions++;
                return admission;
            }

            @Override
            public boolean routes(ReviewScope scope, SealedReviewRef sealed, FrozenRoute frozen) {
                return true;
            }
        };
        var rules = new ReviewKindRules(reviewRows, authority, routes, onWork, sealCommit);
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
        sealBoardReview("COMPLETE");
    }

    /** With board reviews on, the request is prepared on the admitted route, which is frozen once. */
    @Test
    void shouldPrepareABoardReviewWhileTheWorkspaceTakesBoardReviews() {
        BoardAttemptLease lease = leased();

        assertThat(prepare(lease)).isEqualTo(new PrepareResult.Prepared(route, List.of()));
        assertThat(row("mentor_attempt", lease.attemptId()))
                .containsEntry("route_payer", "WORKSPACE")
                .containsEntry("route_model_id", 11L);
        assertThat(feedback()).isEmpty();
    }

    /**
     * The seal can come before the review's job ends. While the review runs, the claim leases nothing: the attempt stays
     * queued with no claim spent and the request stays open. Once the review ends, the next claim prepares it.
     */
    @Test
    void shouldClaimNothingWhileTheBoardReviewRunsAndPrepareItOnceTheReviewEnded() {
        // A terminal review keeps its status, so the running review is a second seal; the first one is not due.
        owner.update("UPDATE mentor_attempt SET due_at = now() + interval '1 hour' WHERE request_id = ?", request);
        sealBoardReview("RUNNING");

        assertThat(claim(board, WorkClass.BACKGROUND, 1, LEASE)).isEmpty();
        assertThat(owner.queryForMap(
                        "SELECT state, claims, due_at > now() AS waits FROM mentor_attempt WHERE request_id = ?",
                        request))
                .containsEntry("state", "QUEUED")
                .containsEntry("claims", 0)
                .containsEntry("waits", true);
        assertThat(row("mentor_request", request))
                .containsEntry("state", "OPEN")
                .containsEntry("end_reason", null);
        assertThat(feedback()).isEmpty();

        owner.update("UPDATE review SET status = 'COMPLETE', completed_at = now() WHERE id = ?", review);
        owner.update("UPDATE mentor_attempt SET due_at = now() - interval '1 second' WHERE request_id = ?", request);
        BoardAttemptLease lease = leased();

        assertThat(prepare(lease)).isEqualTo(new PrepareResult.Prepared(route, List.of()));
    }

    /**
     * The board AI rule is asked only once the review has ended. A rule that is off while the review runs ends nothing,
     * so a board whose rule is on again by the time the review ends gets its review prepared.
     */
    @Test
    void shouldEndNothingWhileTheBoardReviewRunsAndBoardReviewsAreOff() {
        owner.update("UPDATE mentor_attempt SET due_at = now() + interval '1 hour' WHERE request_id = ?", request);
        sealBoardReview("RUNNING");
        boardReviewsOff();

        assertThat(claim(board, WorkClass.BACKGROUND, 1, LEASE)).isEmpty();
        assertThat(row("mentor_request", request))
                .containsEntry("state", "OPEN")
                .containsEntry("end_reason", null);
        assertThat(feedback()).isEmpty();

        owner.update("UPDATE workspace SET board_reviews_enabled = true WHERE id = ?", seeds.workspace());
        owner.update("UPDATE review SET status = 'COMPLETE', completed_at = now() WHERE id = ?", review);
        owner.update("UPDATE mentor_attempt SET due_at = now() - interval '1 second' WHERE request_id = ?", request);

        assertThat(prepare(leased())).isEqualTo(new PrepareResult.Prepared(route, List.of()));
    }

    /** The setting turns off after the claim: prepare fails the request. */
    @Test
    void shouldFailTheRequestAtPrepareWhenBoardReviewsTurnOffAfterTheClaim() {
        BoardAttemptLease lease = leased();
        boardReviewsOff();

        assertThat(prepare(lease))
                .isEqualTo(new PrepareResult.Refused(MentorAttempt.EndReason.NOT_ADMITTED, MentorRequest.State.FAILED));
        assertThat(row("mentor_request", request))
                .containsEntry("state", "FAILED")
                .containsEntry("end_reason", "BOARD_REVIEWS_OFF")
                .containsEntry("post_outcome", "NOT_RUN");
        assertThat(feedback()).containsExactly("SILENT:BOARD_REVIEWS_OFF");
        assertThat(admissions).isZero();
    }

    /**
     * As the review job's claim: while the board AI rule refuses, a claim leases nothing, even for an attempt that ran
     * before and whose lease lapsed. The request fails as {@code BOARD_REVIEWS_OFF}, no
     * model route is asked, and a replayed claim writes nothing more.
     */
    @Test
    void shouldFailABoardReviewThatTheBoardAiRuleRefusesBeforeAnyClaimEvenOnARetry() {
        owner.update(
                "UPDATE mentor_attempt SET state = 'LEASED', claims = 1, lease_epoch = 1, lease_token = ?,"
                        + " leased_until = now() - interval '1 second' WHERE request_id = ?",
                UUID.randomUUID(),
                request);
        boardReviewsOff();

        assertThat(claim(board, WorkClass.BACKGROUND, 1, LEASE)).isEmpty();
        assertThat(row("mentor_request", request))
                .containsEntry("state", "FAILED")
                .containsEntry("end_reason", "BOARD_REVIEWS_OFF")
                .containsEntry("post_outcome", "NOT_RUN");
        assertThat(owner.queryForList(
                        "SELECT state || ':' || end_reason FROM mentor_attempt WHERE request_id = ?",
                        String.class,
                        request))
                .containsExactly("ENDED:NOT_ADMITTED");
        assertThat(feedback()).containsExactly("SILENT:BOARD_REVIEWS_OFF");

        assertThat(claim(board, WorkClass.BACKGROUND, 1, LEASE)).isEmpty();
        assertThat(feedback()).containsExactly("SILENT:BOARD_REVIEWS_OFF");
        assertThat(admissions).isZero();
    }

    /** The setting turns off between prepare and commit: the commit ends the request, never the decision. */
    @Test
    void shouldEndTheCommitWhenBoardReviewsTurnOffAfterPrepare() {
        BoardAttemptLease lease = leased();
        prepare(lease);
        boardReviewsOff();

        assertThat(commit(lease, SILENT))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.NOT_ADMITTED, MentorRequest.State.FAILED));
        assertThat(row("mentor_request", request)).containsEntry("end_reason", "BOARD_REVIEWS_OFF");
        assertThat(feedback()).containsExactly("SILENT:BOARD_REVIEWS_OFF");
    }

    /** A silent decision settles the request with its post code and records it once. */
    @Test
    void shouldSettleASilentDecisionWithItsPostCodeOnce() {
        BoardAttemptLease lease = leased();
        prepare(lease);

        assertThat(commit(lease, SILENT))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
        assertThat(row("mentor_request", request))
                .containsEntry("end_reason", "REVIEWED")
                .containsEntry("post_outcome", "NOT_ENABLED")
                .containsEntry("work_outcome", null);
        assertThat(feedback()).containsExactly("SILENT:NOT_ENABLED");
        assertThat(commit(lease, SILENT)).isEqualTo(new CommitResult.Lost());
        assertThat(feedback()).containsExactly("SILENT:NOT_ENABLED");
    }

    /**
     * When the route port refuses, because no workspace model may take the board, prepare fails the request as not
     * admitted, before any call.
     */
    @Test
    void shouldFailTheRequestWhenNoWorkspaceModelRoutesIt() {
        admission = new RouteAdmission.Refused("NOT_WORKSPACE_MODEL");

        BoardAttemptLease lease = leased();

        assertThat(prepare(lease))
                .isEqualTo(new PrepareResult.Refused(MentorAttempt.EndReason.NOT_ADMITTED, MentorRequest.State.FAILED));
        assertThat(row("mentor_request", request)).containsEntry("end_reason", "NOT_ADMITTED");
        assertThat(row("mentor_attempt", lease.attemptId())).containsEntry("route_payer", null);
        assertThat(feedback()).containsExactly("SILENT:NOT_ADMITTED");
    }

    /** The read holds under a live lease, and a lost lease reads nothing. */
    @Test
    void shouldHoldForAReadAndLoseItUnderAStaleLease() {
        BoardAttemptLease lease = leased();
        prepare(lease);

        assertThat(read(lease, List.of(review))).isEqualTo(new BoardReadHold.Held());
        var stale = new BoardAttemptLease(
                board,
                lease.attemptId(),
                lease.requestId(),
                lease.requestVersion(),
                lease.workClass(),
                lease.leaseEpoch(),
                UUID.randomUUID(),
                lease.leasedUntil());
        assertThat(read(stale, List.of(review))).isEqualTo(new BoardReadHold.Lost());
    }

    /** The read reports the board's refusal as the request's end, and writes nothing. */
    @Test
    void shouldRefuseTheReadWhileBoardReviewsAreOff() {
        BoardAttemptLease lease = leased();
        prepare(lease);
        boardReviewsOff();

        assertThat(read(lease, List.of(review)))
                .isEqualTo(new BoardReadHold.Refused(MentorRequest.EndReason.BOARD_REVIEWS_OFF));
        assertThat(row("mentor_request", request)).containsEntry("state", "RUNNING");
        assertThat(feedback()).isEmpty();
    }

    /** A board review request ends with a review decision; any other outcome is a defect that writes nothing. */
    @Test
    void shouldRollBackACommitOfABoardReviewWithAnAnswer() {
        BoardAttemptLease lease = leased();
        prepare(lease);

        assertThatThrownBy(() -> commit(lease, new Outcome.Answered(null, "Use a guard clause.")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(row("mentor_request", request)).containsEntry("state", "RUNNING");
        assertThat(row("mentor_attempt", lease.attemptId())).containsEntry("state", "LEASED");
        assertThat(feedback()).isEmpty();
    }

    /** Seeds a sealed board review in this status with its event, its open request and one queued background attempt. */
    private void sealBoardReview(String status) {
        review = UUID.randomUUID();
        owner.update("""
                INSERT INTO review(id, workspace_id, item_id,item_kind, kind, item_version, origin, ordered_at, version_kind,
                    audience, requested_by_id, feedback_producer, status, completed_at)
                VALUES (?, ?, ?, 'design.board', 'ITEM', 'test:1', 'REQUEST', now(), 'SUBMITTED_VERSION', 'BOARD', ?,
                    'BOARD', ?, CASE WHEN ? = 'RUNNING' THEN NULL ELSE now() END)
                """, review, seeds.workspace(), item, seeds.account(), status, status);
        UUID job = seeds.job(review, MentorReviewFixture.DIGEST);
        UUID event = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_event(id, account_id, kind, disposition, workspace_id, review_id, job_id,
                    admission_digest, occurred_at, received_at, owner_kind, board_id)
                VALUES (?, NULL, 'REVIEW_SEALED', 'PENDING', ?, ?, ?, ?, now(), now(), 'BOARD', ?)
                """, event, seeds.workspace(), review, job, MentorReviewFixture.DIGEST, board.boardId());
        request = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, account_id, kind, event_id, review_id, workspace_id, version, state,
                    opened_at, deadline, owner_kind, board_id)
                VALUES (?, NULL, 'REVIEW', ?, ?, ?, 1, 'OPEN', now(), now() + interval '2 hours', 'BOARD', ?)
                """, request, event, review, seeds.workspace(), board.boardId());
        owner.update("UPDATE mentor_event SET disposition = 'OPENED', request_id = ? WHERE id = ?", request, event);
        owner.update("""
                INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, claims,
                    lease_epoch, due_at, deadline, created_at, owner_kind, board_id, workspace_id)
                VALUES (?, NULL, ?, 1, 'BACKGROUND', 'QUEUED', 0, 0, now() - interval '1 minute',
                    now() + interval '1 hour', now(), 'BOARD', ?, ?)
                """, UUID.randomUUID(), request, board.boardId(), seeds.workspace());
    }

    private BoardAttemptLease leased() {
        var leases = claim(board, WorkClass.BACKGROUND, 1, LEASE);
        assertThat(leases).hasSize(1);
        return leases.getFirst();
    }

    /** Turns the workspace's board reviews off. */
    private void boardReviewsOff() {
        owner.update("UPDATE workspace SET board_reviews_enabled = false WHERE id = ?", seeds.workspace());
    }

    private PrepareResult prepare(BoardAttemptLease lease) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> attempts.prepare(lease)));
    }

    private CommitResult commit(BoardAttemptLease lease, Outcome outcome) {
        return Objects.requireNonNull(
                new TransactionTemplate(transactions).execute(status -> attempts.commit(lease, outcome)));
    }

    private List<BoardAttemptLease> claim(ReviewScope.Board owning, WorkClass workClass, int limit, Duration lease) {
        return Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> attempts.claim(owning, workClass, limit, lease)));
    }

    private BoardReadHold read(BoardAttemptLease lease, List<UUID> reviews) {
        return new TransactionTemplate(transactions).execute(status -> attempts.holdForRead(lease, reviews));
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
}
