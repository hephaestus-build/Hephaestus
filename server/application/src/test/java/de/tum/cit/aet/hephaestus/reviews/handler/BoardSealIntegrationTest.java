package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.handler.FeedbackProducerSelection.Choice;
import de.tum.cit.aet.hephaestus.reviews.job.FeedbackProducerReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.AdmissionRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.review.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.admission.ReviewOutputService;
import de.tum.cit.aet.hephaestus.reviews.review.admission.SubmittedResultDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipAbsorptionContributor;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * The seal of a board review against PostgreSQL: the workspace's board review switch decides, never a member's AI
 * choice. {@link #seal} takes the steps of {@code ResultAdmissionService.open} and the seal's choice in their order:
 * the copy fence shared, the board, the submitted version, the review and the job. The decision table without the
 * database is in {@link FeedbackProducerSelectionTest}.
 */
class BoardSealIntegrationTest extends BaseIntegrationTest {
    private static final String DIGEST = "d".repeat(64);

    @Autowired
    private FeedbackProducerSelection selection;

    @Autowired
    private WorkspaceLocks workspaceLocks;

    @Autowired
    private MembershipAbsorptionContributor claims;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private ReviewWriteGuard writeGuard;

    @Autowired
    private ReviewSnapshotQuery snapshots;

    @Autowired
    private ReviewJobRepository jobs;

    @Autowired
    private ResultAdmissionService admission;

    @Autowired
    private JsonMapper json;

    @Autowired
    private ReviewRepository reviewRows;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private BoardStorageData boards;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private final TransactionTemplate ownerTransactions =
            new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(owner.getDataSource())));

    private ReviewIntegrationData.Scenario course;
    private Workspace workspace;
    private long workspaceId;
    private long board;
    private UUID version;
    private long student;
    private long classmate;

    /** A seal's review and job. */
    private record Sealing(UUID review, UUID job) {}

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        var practiced = data.scenario();
        workspace = practiced.workspace();
        workspaceId = Objects.requireNonNull(workspace.getId());
        boards.takesBoardReviews(workspace, true);
        student = account("CLOUD");
        classmate = account("IN_HOUSE_ONLY");
        board = BoardRows.board(workspaceId);
        // A board offers no practice of its own here, so it takes the practice of other work.
        course = data.onOtherWork(practiced, new ItemKind("design.board"), board);
        version = boards.version(workspace, board, student);
    }

    @Test
    void shouldSealForTheBoardWhileTheWorkspaceTakesBoardReviews() {
        var sealing = review(ReviewOrigin.REQUEST);

        assertThat(seal(sealing)).isEqualTo(choice(FeedbackProducer.BOARD, FeedbackProducerReason.BOARD_BOUND));

        assertThat(pin(sealing)).isEqualTo("BOARD");
        assertThat(owner.queryForMap(
                        "SELECT owner_kind, board_id, account_id, disposition, job_id, admission_digest FROM mentor_event"
                                + " WHERE review_id = ? AND kind = 'REVIEW_SEALED'",
                        sealing.review()))
                .containsEntry("owner_kind", "BOARD")
                .containsEntry("board_id", board)
                .containsEntry("account_id", null)
                .containsEntry("disposition", "PENDING")
                .containsEntry("job_id", sealing.job())
                .containsEntry("admission_digest", DIGEST);
        assertThat(boardRecord(sealing)).isEmpty();
    }

    @Test
    void shouldChooseOnceAndWriteNothingNewWhenTheSealRunsAgain() {
        var requested = review(ReviewOrigin.REQUEST);
        var withheld = review(ReviewOrigin.SCHEDULE);
        seal(requested);
        seal(withheld);

        assertThat(seal(requested)).isEqualTo(choice(FeedbackProducer.BOARD, FeedbackProducerReason.INHERITED));
        assertThat(seal(withheld)).isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.INHERITED));

        assertThat(events(requested)).isEqualTo(1);
        assertThat(boardRecord(requested)).isEmpty();
        assertThat(boardRecord(withheld)).containsExactly("SILENT:NOT_REQUESTED");
    }

    /** A member's own AI choice and account status do not decide a board's review. */
    @Test
    void shouldSealForTheBoardWhateverAMembersOwnAiChoice() {
        jdbc.update("UPDATE account SET ai_choice = 'NO_AI', ai_choice_at = now() WHERE id = ?", classmate);
        var noAi = review(ReviewOrigin.REQUEST);
        assertThat(seal(noAi))
                .as("No AI")
                .isEqualTo(choice(FeedbackProducer.BOARD, FeedbackProducerReason.BOARD_BOUND));

        jdbc.update("UPDATE account SET ai_choice = NULL, ai_choice_at = NULL WHERE id = ?", classmate);
        var unchosen = review(ReviewOrigin.REQUEST);
        assertThat(seal(unchosen))
                .as("no choice")
                .isEqualTo(choice(FeedbackProducer.BOARD, FeedbackProducerReason.BOARD_BOUND));

        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", classmate);
        var blocked = review(ReviewOrigin.REQUEST);
        assertThat(seal(blocked))
                .as("a blocked member")
                .isEqualTo(choice(FeedbackProducer.BOARD, FeedbackProducerReason.BOARD_BOUND));
        assertThat(events(noAi) + events(unchosen) + events(blocked)).isEqualTo(3);
    }

    /**
     * The workspace's board reviews are off, whatever the members chose. The seal picks the producer once, so board
     * reviews that come back on later give this review no board feedback.
     */
    @Test
    void shouldGiveOnlyTheObservationsOfAReviewThatSealsWhileBoardReviewsAreOff() {
        boards.takesBoardReviews(workspace, false);
        var sealing = review(ReviewOrigin.REQUEST);
        assertWithheld(sealing, FeedbackProducerReason.BOARD_REVIEWS_OFF);
        boards.takesBoardReviews(workspace, true);

        assertThat(seal(sealing)).isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.INHERITED));
        assertThat(boardRecord(sealing)).containsExactly("SILENT:BOARD_REVIEWS_OFF");
        assertThat(events(sealing)).isZero();
    }

    @Test
    void shouldGiveOnlyTheObservationsOfAReviewThatNobodyRequested() {
        assertWithheld(review(ReviewOrigin.SCHEDULE), FeedbackProducerReason.NOT_REQUESTED);
        assertWithheld(review(ReviewOrigin.EVENT), FeedbackProducerReason.NOT_REQUESTED);
    }

    /** A trial of a board while board reviews are on: its seal still records nothing for the board. */
    @Test
    void shouldRecordNothingForTheBoardWhenATrialOfItSeals() {
        var trial = review(ReviewOrigin.TRIAL);

        assertThat(seal(trial).producer()).isEqualTo(FeedbackProducer.OBSERVATIONS);
        assertThat(boardRecord(trial)).isEmpty();
        assertThat(events(trial)).isZero();
    }

    @Test
    void shouldGiveOnlyTheObservationsOfAnInactiveWorkspace() {
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspaceId);

        assertWithheld(review(ReviewOrigin.REQUEST), FeedbackProducerReason.WORKSPACE_INACTIVE);
    }

    /** A person's issue skips the board rule: LEGACY composes its private feedback, so its seal pins LEGACY. */
    @Test
    void shouldSealAPersonsIssueReviewOnLegacy() {
        var issue = data.onOtherWork(course, new ItemKind("scm.issue"), 43L);
        var pending = admissions.pending(issue, Instant.now(), null);
        var sealing = new Sealing(pending.review().getId(), pending.jobId());

        assertThat(seal(sealing)).isEqualTo(choice(FeedbackProducer.LEGACY, FeedbackProducerReason.GATE_CLOSED));

        assertThat(pin(sealing)).isEqualTo("LEGACY");
        assertThat(boardRecord(sealing)).isEmpty();
        assertThat(events(sealing)).isZero();
    }

    @Test
    void shouldRecordNothingForTheBoardWhenTheSubmittedVersionEnded() {
        var sealing = review(ReviewOrigin.REQUEST);
        owner.update("DELETE FROM captured_version WHERE id = ?", version);

        assertThat(seal(sealing))
                .isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.NO_CURRENT_BOARD));
        assertThat(boardRecord(sealing)).isEmpty();
        assertThat(events(sealing)).isZero();
    }

    @Test
    void shouldRollTheWholeSealBackWhenTheBoardRecordIsRefused() {
        var sealing = review(ReviewOrigin.REQUEST);
        boards.takesBoardReviews(workspace, false);
        // A record that exists already makes the second, different one a refusal.
        owner.update(
                "INSERT INTO review_feedback(id, review_id, workspace_id, audience, state, reason)"
                        + " VALUES (gen_random_uuid(), ?, ?, 'BOARD', 'SILENT', 'X')",
                sealing.review(),
                workspaceId);

        assertThatThrownBy(() -> seal(sealing)).isInstanceOf(RuntimeException.class);

        assertThat(pin(sealing)).isNull();
        assertThat(boardRecord(sealing)).containsExactly("SILENT:X");
    }

    /**
     * The seal reads the review before its lock only as a projection. So the review that it loads under the lock is the
     * committed row, and a cancel that committed in between stays: the seal's later write cannot undo it.
     */
    @Test
    void shouldSeeACancelThatCommitsBetweenTheBoardHoldAndTheReviewLock() {
        var sealing = review(ReviewOrigin.REQUEST);

        boolean cancelled = Objects.requireNonNull(transactions.execute(status -> {
            copies.holdForCapture();
            selection.holdBoard(workspaceId, sealing.review());
            CompletableFuture.runAsync(() ->
                            jdbc.update("UPDATE review SET cancel_requested = true WHERE id = ?", sealing.review()))
                    .orTimeout(20, TimeUnit.SECONDS)
                    .join();
            writeGuard.lock(workspaceId, sealing.review());
            return reviewRows
                    .findByIdAndWorkspaceId(sealing.review(), workspaceId)
                    .orElseThrow()
                    .isCancelRequested();
        }));

        assertThat(cancelled).isTrue();
    }

    /** An admin who turns board reviews off while a seal runs: the seal waits for it and reads the change. */
    @Test
    void shouldReadTheBoardReviewSwitchThatCommitsWhileTheSealWaits() throws Exception {
        var sealing = review(ReviewOrigin.REQUEST);
        var turningOff = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.update("UPDATE workspace SET board_reviews_enabled = false WHERE id = ?", workspaceId));
        var sealed = CompletableFuture.supplyAsync(() -> seal(sealing));
        turningOff.commitAfter(sealed);

        assertThat(sealed.get(20, TimeUnit.SECONDS))
                .isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.BOARD_REVIEWS_OFF));
        assertThat(events(sealing)).isZero();
    }

    /**
     * An account claim deletes the unclaimed account's memberships and then updates the workspace. It locks the
     * workspace first, so while a seal holds the workspace, the claim has locked no membership yet.
     */
    @Test
    void shouldMakeAnAccountClaimWaitAtTheWorkspaceBeforeAnyMembershipRow() throws Exception {
        long claimer = account("CLOUD");
        var sealHolds = HeldTransaction.holdIn(transactions, jdbc, () -> workspaceLocks.holdActive(workspaceId));
        var claiming = CompletableFuture.runAsync(() -> claim(claimer, classmate));

        sealHolds.commitAfter(claiming, () -> {
            assertThat(claiming).isNotDone();
            transactions.executeWithoutResult(status -> assertThat(jdbc.queryForList(
                            "SELECT account_id FROM membership WHERE workspace_id = ? AND account_id = ?"
                                    + " FOR SHARE NOWAIT",
                            workspaceId,
                            classmate))
                    .as("the claim waits at the workspace, before the membership row")
                    .hasSize(1));
        });
        claiming.get(20, TimeUnit.SECONDS);
    }

    /**
     * A member sync holds a workspace and then the accounts of its roster. A claim holds both accounts first, so it
     * locks only the unclaimed account's workspaces, never one where only the claimed account is a member.
     */
    @Test
    void shouldLeaveTheClaimedAccountsOtherWorkspacesUnlocked() throws Exception {
        long claimer = account("CLOUD");
        var elsewhere = data.scenario().workspace();
        memberships.createMembership(elsewhere, claimer, WorkspaceRole.MEMBER);
        var syncing = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.queryForList("SELECT id FROM workspace WHERE id = ? FOR UPDATE", elsewhere.getId()));
        var locking = CompletableFuture.runAsync(
                () -> transactions.executeWithoutResult(status -> claims.beforeAbsorb(claimer, classmate)));
        try {
            locking.get(20, TimeUnit.SECONDS);
        } finally {
            syncing.commitAfter(locking);
        }
    }

    /** An account claim of a member and a seal, in both orders, never deadlock. */
    @Test
    void shouldOrderTheSealAndAnAccountClaim() throws Exception {
        long claimer = account("CLOUD");
        var first = review(ReviewOrigin.REQUEST);
        var answer = new AtomicReference<Choice>();
        var holding = HeldTransaction.holdIn(transactions, jdbc, () -> answer.set(sealSteps(first)));
        var claimingAfter = CompletableFuture.runAsync(() -> claim(claimer, classmate));
        holding.commitAfter(claimingAfter, () -> assertThat(claimingAfter).isNotDone());
        claimingAfter.get(20, TimeUnit.SECONDS);
        assertThat(answer.get())
                .as("seal first")
                .isEqualTo(choice(FeedbackProducer.BOARD, FeedbackProducerReason.BOARD_BOUND));

        long another = account("CLOUD");
        var later = review(ReviewOrigin.REQUEST);
        var claiming = HeldTransaction.holdIn(transactions, jdbc, () -> claimInTransaction(claimer, another));
        var sealing = CompletableFuture.supplyAsync(() -> seal(later));
        claiming.commitAfter(sealing);
        assertThat(sealing.get(20, TimeUnit.SECONDS))
                .as("claim first: the seal waits at the workspace")
                .isEqualTo(choice(FeedbackProducer.BOARD, FeedbackProducerReason.BOARD_BOUND));
    }

    private void claim(long claimed, long unclaimed) {
        transactions.executeWithoutResult(status -> claimInTransaction(claimed, unclaimed));
    }

    /** The membership steps of an account claim: the workspaces first, then the delete of the old memberships. */
    private void claimInTransaction(long claimed, long unclaimed) {
        claims.beforeAbsorb(claimed, unclaimed);
        claims.finish(claimed, unclaimed);
    }

    /** The board's event is the board's, and it goes with its review. */
    @Test
    void shouldKeepTheBoardEventFromAnyMemberAndRemoveItWithTheReview() {
        var sealing = review(ReviewOrigin.REQUEST);
        seal(sealing);

        transactions.executeWithoutResult(status -> {
            owners.ofJob(student);
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM mentor_event WHERE review_id = ?", Integer.class, sealing.review()))
                    .as("a member's binding reads nothing of the board")
                    .isZero();
            jdbc.update("DELETE FROM mentor_event WHERE review_id = ?", sealing.review());
        });
        assertThat(events(sealing))
                .as("a member's erasure deletes nothing of the board")
                .isEqualTo(1);

        // A workspace purge and the retention of reviews delete the review; its foreign key takes the event along.
        jdbc.update("DELETE FROM review_item WHERE review_id = ?", sealing.review());
        jdbc.update("DELETE FROM review_job WHERE review_id = ?", sealing.review());
        jdbc.update("DELETE FROM review WHERE id = ?", sealing.review());
        assertThat(events(sealing))
                .as("the review's deletion deletes its event")
                .isZero();
    }

    /**
     * Two checks that meet at the one correction of a practice: the second waits at the locks that a check and a seal
     * share, reads the grant of the first, and gets none.
     */
    @Test
    void shouldGrantTheOneCorrectionOnceWhenTwoChecksMeet() throws Exception {
        var pending = admissions.pending(
                course,
                version.toString(),
                ReviewOrigin.REQUEST,
                ReviewVersionKind.SUBMITTED_VERSION,
                ReviewAudience.BOARD);
        admissions.running(pending, 0);
        var staging = mock(PracticeResultStaging.class);
        when(staging.check(any(), any()))
                .thenReturn(List.of(new ReviewOutputService.Refused(
                        CandidateRefusal.CITATION_ELEMENT_UNRESOLVED, "they cross [12:8] lines 8-9")));
        var corrections = new ResultCorrections(
                admission,
                staging,
                jobs,
                mock(AttemptCopyReceipts.class),
                json,
                Objects.requireNonNull(transactions.getTransactionManager()));

        var granted = new AtomicReference<Boolean>();
        var holding = HeldTransaction.holdIn(
                transactions, jdbc, () -> granted.set(correctable(corrections, pending, "first")));
        var meeting = CompletableFuture.supplyAsync(() -> correctable(corrections, pending, "second"));
        holding.commitAfter(meeting, () -> assertThat(meeting).isNotDone());

        assertThat(granted.get()).isTrue();
        assertThat(meeting.get(20, TimeUnit.SECONDS)).isFalse();
        assertThat(jdbc.queryForObject(
                        "SELECT jsonb_array_length(capture -> 'corrections') FROM review_job WHERE id = ?",
                        Integer.class,
                        pending.jobId()))
                .isOne();
    }

    private boolean correctable(ResultCorrections corrections, ReviewAdmissionData.Pending pending, String summary) {
        UUID review = pending.review().getId();
        UUID run = Objects.requireNonNull(
                jdbc.queryForObject("SELECT run_id FROM review_job WHERE id = ?", UUID.class, pending.jobId()));
        return corrections
                .check(
                        new ResultAdmissionService.AdmissionIdentity(pending.jobId(), workspaceId, 0, run),
                        new AdmissionRequestDTO(
                                SandboxLayout.PRACTICE_CONTRACT_VERSION,
                                review,
                                pending.jobId(),
                                0,
                                List.of(new SubmittedResultDTO(
                                        course.practice().getSlug(),
                                        String.valueOf(board),
                                        version.toString(),
                                        json.createObjectNode().put("summary", summary),
                                        List.of())),
                                List.of(),
                                null))
                .correctable();
    }

    /** A deletion of the version and a seal of its review, in both orders, never deadlock. */
    @Test
    void shouldOrderTheSealAfterAVersionDeletionThatHoldsIt() throws Exception {
        var first = review(ReviewOrigin.REQUEST);
        var deleting = HeldTransaction.holdIn(
                ownerTransactions, owner, () -> owner.update("DELETE FROM captured_version WHERE id = ?", version));
        var sealing = CompletableFuture.supplyAsync(() -> seal(first));
        deleting.commitAfter(sealing);
        assertThat(sealing.get(20, TimeUnit.SECONDS))
                .as("deletion first: the version ended")
                .isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.NO_CURRENT_BOARD));
        assertThat(boardRecord(first)).isEmpty();
    }

    @Test
    void shouldMakeAVersionDeletionWaitForTheSeal() throws Exception {
        var sealing = review(ReviewOrigin.REQUEST);
        var answer = new AtomicReference<Choice>();
        var holding = HeldTransaction.holdIn(transactions, jdbc, () -> answer.set(sealSteps(sealing)));
        var deleting =
                CompletableFuture.runAsync(() -> owner.update("DELETE FROM captured_version WHERE id = ?", version));

        holding.commitAfter(deleting, () -> assertThat(deleting).isNotDone());
        deleting.get(20, TimeUnit.SECONDS);

        assertThat(answer.get())
                .as("seal first")
                .isEqualTo(choice(FeedbackProducer.BOARD, FeedbackProducerReason.BOARD_BOUND));
    }

    /** An erasure takes the copy fence exclusive first, so it and the seal wait for each other only there. */
    @Test
    void shouldOrderTheSealAndAMembersErasureAtTheCopyFence() throws Exception {
        var first = review(ReviewOrigin.REQUEST);
        var answer = new AtomicReference<Choice>();
        var holding = HeldTransaction.holdIn(transactions, jdbc, () -> answer.set(sealSteps(first)));
        var erasingAfter = CompletableFuture.runAsync(() -> erase(classmate));
        holding.commitAfter(erasingAfter, () -> assertThat(erasingAfter).isNotDone());
        erasingAfter.get(20, TimeUnit.SECONDS);
        assertThat(answer.get())
                .as("seal first")
                .isEqualTo(choice(FeedbackProducer.BOARD, FeedbackProducerReason.BOARD_BOUND));
        assertThat(events(first)).as("the board's event stays").isEqualTo(1);

        var later = review(ReviewOrigin.REQUEST);
        var erasing = HeldTransaction.holdIn(transactions, jdbc, () -> eraseInTransaction(student));
        var sealing = CompletableFuture.supplyAsync(() -> seal(later));
        erasing.commitAfter(sealing);
        assertThat(sealing.get(20, TimeUnit.SECONDS))
                .as("erasure first: the seal waits at the copy fence, and the board's work stays the board's")
                .isEqualTo(choice(FeedbackProducer.BOARD, FeedbackProducerReason.BOARD_BOUND));
    }

    private void erase(long account) {
        transactions.executeWithoutResult(status -> eraseInTransaction(account));
    }

    /** The first steps of an account erasure: the copy fence exclusive, then the account. */
    private void eraseInTransaction(long account) {
        copies.holdForErasure();
        jdbc.update("UPDATE account SET status = 'DELETING' WHERE id = ?", account);
    }

    /**
     * A workspace purge holds the workspace first, then deletes its boards. The seal holds the workspace before the
     * board, so the two wait for each other only there, in both orders.
     */
    @Test
    void shouldOrderTheSealAndAWorkspacePurge() throws Exception {
        var first = review(ReviewOrigin.REQUEST);
        var answer = new AtomicReference<Choice>();
        var holding = HeldTransaction.holdIn(transactions, jdbc, () -> answer.set(sealSteps(first)));
        var purgingAfter =
                CompletableFuture.runAsync(() -> ownerTransactions.executeWithoutResult(status -> purgeBoards()));
        holding.commitAfter(purgingAfter, () -> assertThat(purgingAfter).isNotDone());
        purgingAfter.get(20, TimeUnit.SECONDS);
        assertThat(answer.get())
                .as("seal first")
                .isEqualTo(choice(FeedbackProducer.BOARD, FeedbackProducerReason.BOARD_BOUND));

        board = BoardRows.board(workspaceId);
        course = data.onOtherWork(course, new ItemKind("design.board"), board);
        version = boards.version(workspace, board, student);
        var later = review(ReviewOrigin.REQUEST);
        var purging = HeldTransaction.holdIn(ownerTransactions, owner, this::purgeBoards);
        var sealing = CompletableFuture.supplyAsync(() -> seal(later));
        purging.commitAfter(sealing);
        assertThat(sealing.get(20, TimeUnit.SECONDS))
                .as("purge first: the seal waits at the workspace and finds no board")
                .isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.NO_CURRENT_BOARD));
    }

    /** The first steps of a workspace purge: the workspace row, then the captured boards. */
    private void purgeBoards() {
        owner.queryForList("SELECT id FROM workspace WHERE id = ? FOR UPDATE", workspaceId);
        owner.update("DELETE FROM captured_version WHERE workspace_id = ?", workspaceId);
        owner.update("DELETE FROM captured_work WHERE workspace_id = ?", workspaceId);
    }

    private void assertWithheld(Sealing sealing, FeedbackProducerReason reason) {
        assertThat(seal(sealing)).as(reason.name()).isEqualTo(choice(FeedbackProducer.OBSERVATIONS, reason));
        assertThat(pin(sealing)).isEqualTo("OBSERVATIONS");
        assertThat(boardRecord(sealing)).containsExactly("SILENT:" + reason.name());
        assertThat(events(sealing)).isZero();
    }

    private Choice seal(Sealing sealing) {
        return Objects.requireNonNull(transactions.execute(status -> sealSteps(sealing)));
    }

    /** In the caller's transaction: the copy fence, then the steps of the opener and the seal. */
    private Choice sealSteps(Sealing sealing) {
        copies.holdForCapture();
        return steps(sealing);
    }

    private Choice steps(Sealing sealing) {
        var hold = selection.holdBoard(workspaceId, sealing.review());
        boolean ended = writeGuard.holdsEndedVersion(workspaceId, sealing.review());
        writeGuard.lock(workspaceId, sealing.review());
        var job =
                jobs.findByIdAndWorkspaceIdForUpdate(sealing.job(), workspaceId).orElseThrow();
        if (ended) return selection.observationsOnly(job, hold);
        var review = snapshots.find(workspaceId, sealing.review()).orElseThrow();
        return selection.choose(job, review, DIGEST, hold);
    }

    /** A review of the board's submitted version, with its job. */
    private Sealing review(ReviewOrigin origin) {
        var pending = admissions.pending(
                course, version.toString(), origin, ReviewVersionKind.SUBMITTED_VERSION, ReviewAudience.BOARD);
        return new Sealing(pending.review().getId(), pending.jobId());
    }

    private long account(String aiChoice) {
        long account =
                Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                        .getId());
        jdbc.update("UPDATE account SET ai_choice = ?, ai_choice_at = now() WHERE id = ?", aiChoice, account);
        memberships.createMembership(workspace, account, WorkspaceRole.MEMBER);
        return account;
    }

    private @Nullable String pin(Sealing sealing) {
        return jdbc.queryForObject("SELECT feedback_producer FROM review WHERE id = ?", String.class, sealing.review());
    }

    private List<@Nullable String> boardRecord(Sealing sealing) {
        return owner.queryForList(
                "SELECT state || ':' || coalesce(reason, 'null') FROM review_feedback WHERE review_id = ?",
                String.class,
                sealing.review());
    }

    private int events(Sealing sealing) {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT count(*) FROM mentor_event WHERE review_id = ? AND kind = 'REVIEW_SEALED'",
                Integer.class,
                sealing.review()));
    }

    private static Choice choice(FeedbackProducer producer, FeedbackProducerReason reason) {
        return new Choice(producer, reason);
    }
}
