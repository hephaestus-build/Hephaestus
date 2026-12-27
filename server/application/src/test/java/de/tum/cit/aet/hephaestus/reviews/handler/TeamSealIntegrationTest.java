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
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * The seal of a team's review (RV1-DESIGN.md T2 to T19, with the 11-30 amendment: the workspace's team AI rule decides,
 * never a member's AI choice) against PostgreSQL. {@link #seal} takes the steps of
 * {@code ResultAdmissionService.open} and the seal's choice in their order: the copy fence shared, the team, the
 * submitted version, the review and the job. The decision table without the database is in
 * {@link FeedbackProducerSelectionTest}.
 */
class TeamSealIntegrationTest extends BaseIntegrationTest {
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

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private ReviewIntegrationData.Scenario course;
    private Workspace workspace;
    private long workspaceId;
    private UUID team;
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
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", workspaceId);
        team = team();
        student = member(team, "CLOUD");
        classmate = member(team, "IN_HOUSE_ONLY");
        board = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at) VALUES (?, ?, 'team.board', now())"
                        + " RETURNING id",
                Long.class,
                workspaceId,
                team));
        // No team kind offers practices yet, so the team's board takes the practice of other work.
        course = data.onOtherWork(practiced, new ItemKind("team.board"), board);
        version = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at) VALUES (?, ?, ?, 1, ?, now(), gen_random_uuid(),"
                        + " 'AVAILABLE', now() + interval '30 days')",
                version,
                workspaceId,
                board,
                student);
    }

    @Test
    void shouldSealForTheTeamWhenTheWorkspaceRulePermitsTeamWork() {
        var sealing = review(ReviewOrigin.REQUEST, team);

        assertThat(seal(sealing)).as("T3").isEqualTo(choice(FeedbackProducer.TEAM, FeedbackProducerReason.TEAM_BOUND));

        assertThat(pin(sealing)).isEqualTo("TEAM");
        assertThat(owner.queryForMap(
                        "SELECT owner_kind, team_id, account_id, disposition, job_id, admission_digest FROM mentor_event"
                                + " WHERE review_id = ? AND kind = 'REVIEW_SEALED'",
                        sealing.review()))
                .containsEntry("owner_kind", "TEAM")
                .containsEntry("team_id", team)
                .containsEntry("account_id", null)
                .containsEntry("disposition", "PENDING")
                .containsEntry("job_id", sealing.job())
                .containsEntry("admission_digest", DIGEST);
        assertThat(teamFeedback(sealing)).isEmpty();
    }

    @Test
    void shouldChooseOnceAndWriteNothingNewWhenTheSealRunsAgain() {
        var team = review(ReviewOrigin.REQUEST, this.team);
        var withheld = review(ReviewOrigin.SCHEDULE, this.team);
        seal(team);
        seal(withheld);

        assertThat(seal(team)).as("T4").isEqualTo(choice(FeedbackProducer.TEAM, FeedbackProducerReason.INHERITED));
        assertThat(seal(withheld)).isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.INHERITED));

        assertThat(events(team)).isEqualTo(1);
        assertThat(teamFeedback(team)).isEmpty();
        assertThat(teamFeedback(withheld)).containsExactly("SILENT:NOT_REQUESTED");
    }

    /** T5: a member's own AI choice and account status do not decide team work. */
    @Test
    void shouldSealForTheTeamWhateverAMembersOwnAiChoice() {
        jdbc.update("UPDATE account SET ai_choice = 'NO_AI', ai_choice_at = now() WHERE id = ?", classmate);
        var noAi = review(ReviewOrigin.REQUEST, team);
        assertThat(seal(noAi)).as("No AI").isEqualTo(choice(FeedbackProducer.TEAM, FeedbackProducerReason.TEAM_BOUND));

        jdbc.update("UPDATE account SET ai_choice = NULL, ai_choice_at = NULL WHERE id = ?", classmate);
        var unchosen = review(ReviewOrigin.REQUEST, team);
        assertThat(seal(unchosen))
                .as("no choice")
                .isEqualTo(choice(FeedbackProducer.TEAM, FeedbackProducerReason.TEAM_BOUND));

        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", classmate);
        var blocked = review(ReviewOrigin.REQUEST, team);
        assertThat(seal(blocked))
                .as("a blocked member")
                .isEqualTo(choice(FeedbackProducer.TEAM, FeedbackProducerReason.TEAM_BOUND));
        assertThat(events(noAi) + events(unchosen) + events(blocked)).isEqualTo(3);
    }

    /**
     * T5: the team mentor, the workspace's rule for team AI, is off, whatever the members chose. The seal picks the
     * producer once, so a rule that comes back on later gives this review no team message.
     */
    @Test
    void shouldGiveOnlyTheObservationsOfAReviewThatSealsWhileTheWorkspaceRuleIsOff() {
        jdbc.update("UPDATE workspace SET team_mentor_enabled = false WHERE id = ?", workspaceId);
        var sealing = review(ReviewOrigin.REQUEST, team);
        assertWithheld(sealing, FeedbackProducerReason.TEAM_AI_NOT_PERMITTED); // T5

        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", workspaceId);

        assertThat(seal(sealing)).isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.INHERITED));
        assertThat(teamFeedback(sealing)).containsExactly("SILENT:TEAM_AI_NOT_PERMITTED");
        assertThat(events(sealing)).isZero();
    }

    @Test
    void shouldGiveOnlyTheObservationsWithoutACurrentTeamOfTheWork() {
        var another = team();
        member(another, "CLOUD");
        assertWithheld(review(ReviewOrigin.REQUEST, another), FeedbackProducerReason.NO_CURRENT_TEAM); // T7
        var empty = team();
        assertWithheld(review(ReviewOrigin.REQUEST, empty), FeedbackProducerReason.NO_CURRENT_TEAM); // T7
        // A team of another workspace never reaches a seal: ReviewRecorder refuses the review.
    }

    @Test
    void shouldGiveOnlyTheObservationsOfAReviewThatNobodyRequested() {
        assertWithheld(review(ReviewOrigin.SCHEDULE, team), FeedbackProducerReason.NOT_REQUESTED); // T8
        assertWithheld(review(ReviewOrigin.EVENT, team), FeedbackProducerReason.NOT_REQUESTED); // T8
    }

    /**
     * ADR 0118, amendment of 2026-12-09: a trial of the team's board is for the team and the team mentor is on, and its
     * seal still records nothing for the team.
     */
    @Test
    void shouldRecordNothingForTheTeamWhenATrialOfItsBoardSeals() {
        var trial = review(ReviewOrigin.TRIAL, team);

        assertThat(seal(trial).producer()).isEqualTo(FeedbackProducer.OBSERVATIONS);
        assertThat(teamFeedback(trial)).isEmpty();
        assertThat(events(trial)).isZero();
    }

    @Test
    void shouldGiveOnlyTheObservationsOfAnInactiveWorkspace() {
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspaceId);

        assertWithheld(review(ReviewOrigin.REQUEST, team), FeedbackProducerReason.TEAM_MENTORING_OFF); // T2
    }

    @Test
    void shouldRecordNothingForATeamThatDoesNotReadTheReview() {
        for (var audience : List.of(ReviewAudience.PERSONAL, ReviewAudience.OPERATIONAL)) {
            var sealing = review(ReviewOrigin.REQUEST, audience, null);
            assertThat(seal(sealing))
                    .as("T14: " + audience)
                    .isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.NOT_TEAM_AUDIENCE));
            assertThat(pin(sealing)).isEqualTo("OBSERVATIONS");
            assertThat(teamFeedback(sealing)).isEmpty();
        }
    }

    /** A person's issue skips the team rule: LEGACY composes its private feedback, so its seal pins LEGACY. */
    @Test
    void shouldSealAPersonsIssueReviewOnLegacy() {
        var issue = data.onOtherWork(course, new ItemKind("scm.issue"), 43L);
        var pending = admissions.pending(issue, Instant.now(), null);
        var sealing = new Sealing(pending.review().getId(), pending.jobId());

        assertThat(seal(sealing)).isEqualTo(choice(FeedbackProducer.LEGACY, FeedbackProducerReason.GATE_CLOSED));

        assertThat(pin(sealing)).isEqualTo("LEGACY");
        assertThat(teamFeedback(sealing)).isEmpty();
        assertThat(events(sealing)).isZero();
    }

    @Test
    void shouldRecordNothingForTheTeamWhenTheSubmittedVersionEnded() {
        var sealing = review(ReviewOrigin.REQUEST, team);
        jdbc.update("UPDATE team_item_version SET state = 'WITHDRAWN' WHERE id = ?", version);

        assertThat(seal(sealing))
                .as("T15")
                .isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.NO_CURRENT_TEAM));
        assertThat(teamFeedback(sealing)).isEmpty();
        assertThat(events(sealing)).isZero();
    }

    @Test
    void shouldRollTheWholeSealBackWhenTheTeamRecordIsRefused() {
        var sealing = review(ReviewOrigin.REQUEST, team);
        jdbc.update("UPDATE workspace SET team_mentor_enabled = false WHERE id = ?", workspaceId);
        // A record that exists already makes the second, different one a refusal.
        owner.update(
                "INSERT INTO review_feedback(id, review_id, workspace_id, audience, state, reason)"
                        + " VALUES (gen_random_uuid(), ?, ?, 'TEAM', 'SILENT', 'X')",
                sealing.review(),
                workspaceId);

        assertThatThrownBy(() -> seal(sealing)).as("T16").isInstanceOf(RuntimeException.class);

        assertThat(pin(sealing)).isNull();
        assertThat(teamFeedback(sealing)).containsExactly("SILENT:X");
    }

    /** T9: a leave waits for the seal's member locks, and the seal's answer stands. A join does not change it. */
    @Test
    void shouldMakeALeaveWaitForTheSealAndKeepItsAnswer() throws Exception {
        var sealing = review(ReviewOrigin.REQUEST, team);
        var answer = new AtomicReference<Choice>();
        var holding = HeldTransaction.holdIn(transactions, jdbc, () -> answer.set(sealSteps(sealing)));
        long joiner = account("NO_AI");
        add(team, joiner);
        var leaving = CompletableFuture.runAsync(() ->
                jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, classmate));

        holding.commitAfter(leaving, () -> assertThat(leaving).isNotDone());
        leaving.get(20, TimeUnit.SECONDS);

        assertThat(answer.get()).isEqualTo(choice(FeedbackProducer.TEAM, FeedbackProducerReason.TEAM_BOUND));
    }

    /**
     * The seal reads the review before its lock only as a projection. So the review that it loads under the lock is the
     * committed row, and a cancel that committed in between stays: the seal's later write cannot undo it.
     */
    @Test
    void shouldSeeACancelThatCommitsBetweenTheTeamHoldAndTheReviewLock() {
        var sealing = review(ReviewOrigin.REQUEST, team);

        boolean cancelled = Objects.requireNonNull(transactions.execute(status -> {
            copies.holdForCapture();
            selection.holdTeam(workspaceId, sealing.review());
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

    /** T5: an admin who turns the team mentor off while a seal runs: the seal waits for it and reads the change. */
    @Test
    void shouldReadTheTeamMentorSwitchThatCommitsWhileTheSealWaits() throws Exception {
        var sealing = review(ReviewOrigin.REQUEST, team);
        var turningOff = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.update("UPDATE workspace SET team_mentor_enabled = false WHERE id = ?", workspaceId));
        var sealed = CompletableFuture.supplyAsync(() -> seal(sealing));
        turningOff.commitAfter(sealed);

        assertThat(sealed.get(20, TimeUnit.SECONDS))
                .isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.TEAM_AI_NOT_PERMITTED));
        assertThat(events(sealing)).isZero();
    }

    /**
     * An account claim deletes the unclaimed account's memberships, which cascades to its team memberships and then
     * updates the workspace. It locks the workspace first, so while a seal holds the workspace, the claim has locked no
     * team member yet.
     */
    @Test
    void shouldMakeAnAccountClaimWaitAtTheWorkspaceBeforeAnyTeamRow() throws Exception {
        long claimer = account("CLOUD");
        var sealHolds = HeldTransaction.holdIn(transactions, jdbc, () -> workspaceLocks.holdActive(workspaceId));
        var claiming = CompletableFuture.runAsync(() -> claim(claimer, classmate));

        sealHolds.commitAfter(claiming, () -> {
            assertThat(claiming).isNotDone();
            transactions.executeWithoutResult(status -> assertThat(jdbc.queryForList(
                            "SELECT id FROM project_team_member WHERE team_id = ? AND account_id = ? FOR SHARE NOWAIT",
                            team,
                            classmate))
                    .as("the claim waits at the workspace, before the member row")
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
        var first = review(ReviewOrigin.REQUEST, team);
        var answer = new AtomicReference<Choice>();
        var holding = HeldTransaction.holdIn(transactions, jdbc, () -> answer.set(sealSteps(first)));
        var claimingAfter = CompletableFuture.runAsync(() -> claim(claimer, classmate));
        holding.commitAfter(claimingAfter, () -> assertThat(claimingAfter).isNotDone());
        claimingAfter.get(20, TimeUnit.SECONDS);
        assertThat(answer.get())
                .as("seal first")
                .isEqualTo(choice(FeedbackProducer.TEAM, FeedbackProducerReason.TEAM_BOUND));

        long another = member(team, "CLOUD");
        var later = review(ReviewOrigin.REQUEST, team);
        var claiming = HeldTransaction.holdIn(transactions, jdbc, () -> claimInTransaction(claimer, another));
        var sealing = CompletableFuture.supplyAsync(() -> seal(later));
        claiming.commitAfter(sealing);
        assertThat(sealing.get(20, TimeUnit.SECONDS))
                .as("claim first: the seal waits at the workspace; the submitter is still a member")
                .isEqualTo(choice(FeedbackProducer.TEAM, FeedbackProducerReason.TEAM_BOUND));
    }

    private void claim(long claimed, long unclaimed) {
        transactions.executeWithoutResult(status -> claimInTransaction(claimed, unclaimed));
    }

    /** The membership steps of an account claim: the workspaces first, then the delete of the old memberships. */
    private void claimInTransaction(long claimed, long unclaimed) {
        claims.beforeAbsorb(claimed, unclaimed);
        claims.finish(claimed, unclaimed);
    }

    /** T10 to T12: the team's event is the team's, and it goes with its review. */
    @Test
    void shouldKeepTheTeamEventFromAnyMemberAndRemoveItWithTheReview() {
        var sealing = review(ReviewOrigin.REQUEST, team);
        seal(sealing);

        transactions.executeWithoutResult(status -> {
            owners.ofJob(student);
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM mentor_event WHERE review_id = ?", Integer.class, sealing.review()))
                    .as("T11: a member's binding reads nothing of the team")
                    .isZero();
            jdbc.update("DELETE FROM mentor_event WHERE review_id = ?", sealing.review());
        });
        assertThat(events(sealing))
                .as("T10: a member's erasure deletes nothing of the team")
                .isEqualTo(1);

        // A workspace purge and the retention of reviews delete the review; its foreign key takes the event along.
        jdbc.update("DELETE FROM review_item WHERE review_id = ?", sealing.review());
        jdbc.update("DELETE FROM review_job WHERE review_id = ?", sealing.review());
        jdbc.update("DELETE FROM review WHERE id = ?", sealing.review());
        assertThat(events(sealing))
                .as("T12: the review's deletion deletes its event")
                .isZero();
    }

    /**
     * Two checks that meet at the last correction of a practice: the second waits at the locks that a check and a seal
     * share, reads the grant of the first, and gets none.
     */
    @Test
    void shouldGrantTheLastCorrectionOnceWhenTwoChecksMeet() throws Exception {
        var pending = admissions.pending(
                course,
                version.toString(),
                ReviewOrigin.REQUEST,
                ReviewVersionKind.SUBMITTED_VERSION,
                ReviewAudience.TEAM,
                team);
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
                snapshots,
                json,
                Objects.requireNonNull(transactions.getTransactionManager()));
        assertThat(correctable(corrections, pending, "first")).isTrue();
        assertThat(correctable(corrections, pending, "second")).isTrue();

        var last = new AtomicReference<Boolean>();
        var holding =
                HeldTransaction.holdIn(transactions, jdbc, () -> last.set(correctable(corrections, pending, "third")));
        var meeting = CompletableFuture.supplyAsync(() -> correctable(corrections, pending, "fourth"));
        holding.commitAfter(meeting, () -> assertThat(meeting).isNotDone());

        assertThat(last.get()).isTrue();
        assertThat(meeting.get(20, TimeUnit.SECONDS)).isFalse();
        assertThat(jdbc.queryForObject(
                        "SELECT jsonb_array_length(capture -> 'corrections') FROM review_job WHERE id = ?",
                        Integer.class,
                        pending.jobId()))
                .isEqualTo(3);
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
                                        List.of(),
                                        null)),
                                List.of(),
                                null))
                .correctable();
    }

    /** T17: a team removal and a seal of its review, in both orders, never deadlock. */
    @Test
    void shouldOrderTheSealAndATeamRemoval() throws Exception {
        var first = review(ReviewOrigin.REQUEST, team);
        var removing = HeldTransaction.holdIn(
                transactions, jdbc, () -> jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", team));
        var sealing = CompletableFuture.supplyAsync(() -> seal(first));
        removing.commitAfter(sealing);
        assertThat(sealing.get(20, TimeUnit.SECONDS))
                .as("removal first: the version ended")
                .isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.NO_CURRENT_TEAM));
        assertThat(teamFeedback(first)).isEmpty();
    }

    @Test
    void shouldMakeATeamRemovalWaitForTheSeal() throws Exception {
        var sealing = review(ReviewOrigin.REQUEST, team);
        var answer = new AtomicReference<Choice>();
        var holding = HeldTransaction.holdIn(transactions, jdbc, () -> answer.set(sealSteps(sealing)));
        var removing = CompletableFuture.runAsync(
                () -> jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", team));

        holding.commitAfter(removing, () -> assertThat(removing).isNotDone());
        removing.get(20, TimeUnit.SECONDS);

        assertThat(answer.get())
                .as("T17, seal first")
                .isEqualTo(choice(FeedbackProducer.TEAM, FeedbackProducerReason.TEAM_BOUND));
    }

    /**
     * T18: the submitter's leave and the seal, in both orders, never deadlock. A leave keeps the submitted versions
     * with the team and deletes only the member's notes (P4), so the seal answers for the team either way.
     */
    @Test
    void shouldOrderTheSealAndTheSubmittersLeave() throws Exception {
        var first = review(ReviewOrigin.REQUEST, team);
        var leaving = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.update(
                        "DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, student));
        var sealing = CompletableFuture.supplyAsync(() -> seal(first));
        leaving.commitAfter(sealing);
        assertThat(sealing.get(20, TimeUnit.SECONDS))
                .as("leave first: the version stays with the team, which still has a member")
                .isEqualTo(choice(FeedbackProducer.TEAM, FeedbackProducerReason.TEAM_BOUND));
        assertThat(jdbc.queryForObject("SELECT state FROM team_item_version WHERE id = ?", String.class, version))
                .isEqualTo("AVAILABLE");

        var later = review(ReviewOrigin.REQUEST, team);
        var answer = new AtomicReference<Choice>();
        add(team, student);
        var holding = HeldTransaction.holdIn(transactions, jdbc, () -> answer.set(sealSteps(later)));
        var leavingAfter = CompletableFuture.runAsync(() ->
                jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, student));
        holding.commitAfter(leavingAfter, () -> assertThat(leavingAfter).isNotDone());
        leavingAfter.get(20, TimeUnit.SECONDS);
        assertThat(answer.get())
                .as("seal first")
                .isEqualTo(choice(FeedbackProducer.TEAM, FeedbackProducerReason.TEAM_BOUND));
    }

    /** T19: an erasure takes the copy fence exclusive first, so it and the seal wait for each other only there. */
    @Test
    void shouldOrderTheSealAndAMembersErasureAtTheCopyFence() throws Exception {
        var first = review(ReviewOrigin.REQUEST, team);
        var answer = new AtomicReference<Choice>();
        var holding = HeldTransaction.holdIn(transactions, jdbc, () -> answer.set(sealSteps(first)));
        var erasingAfter = CompletableFuture.runAsync(() -> erase(classmate));
        holding.commitAfter(erasingAfter, () -> assertThat(erasingAfter).isNotDone());
        erasingAfter.get(20, TimeUnit.SECONDS);
        assertThat(answer.get())
                .as("seal first")
                .isEqualTo(choice(FeedbackProducer.TEAM, FeedbackProducerReason.TEAM_BOUND));
        assertThat(events(first)).as("T10: the team's event stays").isEqualTo(1);

        // The submitter is now the only member, and an erasure of them comes first.
        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, classmate);
        var later = review(ReviewOrigin.REQUEST, team);
        var erasing = HeldTransaction.holdIn(transactions, jdbc, () -> eraseInTransaction(student));
        var sealing = CompletableFuture.supplyAsync(() -> seal(later));
        erasing.commitAfter(sealing);
        assertThat(sealing.get(20, TimeUnit.SECONDS))
                .as("erasure first: the seal waits at the copy fence, and the team's work stays the team's")
                .isEqualTo(choice(FeedbackProducer.TEAM, FeedbackProducerReason.TEAM_BOUND));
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
     * A workspace purge holds the workspace first, then deletes its teams and reviews. The seal holds the workspace
     * before any team row, so the two wait for each other only there, in both orders.
     */
    @Test
    void shouldOrderTheSealAndAWorkspacePurge() throws Exception {
        var first = review(ReviewOrigin.REQUEST, team);
        var answer = new AtomicReference<Choice>();
        var holding = HeldTransaction.holdIn(transactions, jdbc, () -> answer.set(sealSteps(first)));
        var purgingAfter = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> purgeTeams()));
        holding.commitAfter(purgingAfter, () -> assertThat(purgingAfter).isNotDone());
        purgingAfter.get(20, TimeUnit.SECONDS);
        assertThat(answer.get())
                .as("seal first")
                .isEqualTo(choice(FeedbackProducer.TEAM, FeedbackProducerReason.TEAM_BOUND));

        add(team, student);
        var later = review(ReviewOrigin.REQUEST, team);
        var purging = HeldTransaction.holdIn(transactions, jdbc, this::purgeTeams);
        var sealing = CompletableFuture.supplyAsync(() -> seal(later));
        purging.commitAfter(sealing);
        assertThat(sealing.get(20, TimeUnit.SECONDS))
                .as("purge first: the seal waits at the workspace and finds no member")
                .isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.NO_CURRENT_TEAM));
    }

    /** The first steps of a workspace purge: the workspace row, then the team's members. */
    private void purgeTeams() {
        jdbc.queryForList("SELECT id FROM workspace WHERE id = ? FOR UPDATE", workspaceId);
        jdbc.update("DELETE FROM project_team_member WHERE workspace_id = ?", workspaceId);
    }

    private void assertWithheld(Sealing sealing, FeedbackProducerReason reason) {
        assertThat(seal(sealing)).as(reason.name()).isEqualTo(choice(FeedbackProducer.OBSERVATIONS, reason));
        assertThat(pin(sealing)).isEqualTo("OBSERVATIONS");
        assertThat(teamFeedback(sealing)).containsExactly("SILENT:" + reason.name());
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
        var hold = selection.holdTeam(workspaceId, sealing.review());
        boolean ended = writeGuard.holdsEndedVersion(workspaceId, sealing.review());
        writeGuard.lock(workspaceId, sealing.review());
        var job =
                jobs.findByIdAndWorkspaceIdForUpdate(sealing.job(), workspaceId).orElseThrow();
        if (ended) return selection.observationsOnly(job, hold);
        var review = snapshots.find(workspaceId, sealing.review()).orElseThrow();
        return selection.choose(job, review, DIGEST, hold);
    }

    /** A review of the submitted version for {@code audienceTeam}, with its job. */
    private Sealing review(ReviewOrigin origin, UUID audienceTeam) {
        return review(origin, ReviewAudience.TEAM, audienceTeam);
    }

    private Sealing review(ReviewOrigin origin, ReviewAudience audience, @Nullable UUID audienceTeam) {
        var pending = admissions.pending(
                course, version.toString(), origin, ReviewVersionKind.SUBMITTED_VERSION, audience, audienceTeam);
        return new Sealing(pending.review().getId(), pending.jobId());
    }

    private UUID team() {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                id,
                workspaceId);
        return id;
    }

    private long member(UUID teamId, String aiChoice) {
        long account = account(aiChoice);
        add(teamId, account);
        return account;
    }

    private long account(String aiChoice) {
        long account =
                Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                        .getId());
        jdbc.update("UPDATE account SET ai_choice = ?, ai_choice_at = now() WHERE id = ?", aiChoice, account);
        memberships.createMembership(workspace, account, WorkspaceRole.MEMBER);
        return account;
    }

    private void add(UUID teamId, long account) {
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                workspaceId,
                teamId,
                account);
    }

    private @Nullable String pin(Sealing sealing) {
        return jdbc.queryForObject("SELECT feedback_producer FROM review WHERE id = ?", String.class, sealing.review());
    }

    private List<@Nullable String> teamFeedback(Sealing sealing) {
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
