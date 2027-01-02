package de.tum.cit.aet.hephaestus.mentoring.conversations.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.auth.AccountService;
import de.tum.cit.aet.hephaestus.accounts.account.authority.spi.AccountGenerations;
import de.tum.cit.aet.hephaestus.accounts.account.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.metrics.ConversationMetrics;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.Audience;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.ConversationAuthorization;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.ConversationAuthorization.Capture;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.ConversationAuthorization.OnBusy;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.ConversationAuthorization.Recheck;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.Transport;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authority.spi.AuthorityGenerations;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The app rows of the case table in MENTOR-AUTHORIZATION-DESIGN.md. Capture and recheck run as the application's
 * database role, each in its own transaction; the writers are the ones that narrow authority in the product, raced on
 * separate PostgreSQL transactions.
 */
class LocalConversationAuthorizationIntegrationTest extends BaseIntegrationTest {
    private static final Audience APP = new Audience(Transport.APP, null, "thread-1", null);

    @Autowired
    private ConversationAuthorization authorization;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private AccountService accountService;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private MembershipRepository membershipRows;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private Members members;

    @Autowired
    private AccountGenerations accountGenerations;

    @Autowired
    private AuthorityGenerations workspaceGenerations;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
    private long account;
    private long admin;
    private Workspace workspace;

    @BeforeEach
    void setUp() {
        account = account(Account.Status.ACTIVE);
        admin = account(Account.Status.ACTIVE);
        workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                "personal-" + UUID.randomUUID().toString().substring(0, 8)));
        memberships.createMembership(workspace, account, WorkspaceRole.MEMBER);
    }

    @Test
    void shouldStampPersonalAuthorityWithNoWorkspaceWhenAnActiveAccountAsksInTheApp() {
        ScopeStamp stamp = capture(null).orElseThrow();

        assertThat(stamp)
                .isEqualTo(new ScopeStamp(
                        account,
                        accountGeneration(),
                        ScopeStamp.NO_READER_POLICY,
                        ScopeStamp.NO_GRANT,
                        new AuthorityScope.Personal()));
        assertThat(current(stamp, APP)).isTrue();
    }

    @Test
    void shouldStampTheWorkspaceGenerationWhenACurrentMemberAsksInTheApp() {
        ScopeStamp stamp = capture(workspaceId()).orElseThrow();

        assertThat(stamp.authority()).isEqualTo(new AuthorityScope.Workspace(workspaceId(), workspaceGeneration()));
        assertThat(stamp.accountGeneration()).isEqualTo(accountGeneration());
        assertThat(current(stamp, APP)).isTrue();
    }

    @Test
    void shouldRefuseAnAudienceThatIsNotTheAppBeforeItTakesAnyGuard() {
        var slack = new Audience(Transport.SLACK, 7L, "D1", null);
        var connected = new Audience(Transport.APP, 7L, "thread-1", null);
        ScopeStamp stamp = capture(workspaceId()).orElseThrow();

        assertThat(inTransaction(() -> authorization.captureApp(account, slack, null)))
                .isEqualTo(new Capture.Refused());
        assertThat(inTransaction(() -> authorization.captureApp(account, connected, workspaceId())))
                .isEqualTo(new Capture.Refused());
        assertThat(current(stamp, slack)).isFalse();
        assertThat(current(stamp, connected)).isFalse();
    }

    @Test
    void shouldRefuseAnAccountThatIsNotActive() {
        long blocked = account(Account.Status.BLOCKED);
        long unclaimed = account(Account.Status.UNCLAIMED);
        long missing = Long.MAX_VALUE - account;

        for (long refused : new long[] {blocked, unclaimed, missing}) {
            assertThat(inTransaction(() -> authorization.captureApp(refused, APP, null)))
                    .as("account %d", refused)
                    .isEqualTo(new Capture.Refused());
        }
    }

    @Test
    void shouldRefuseASuspendedOrMissingWorkspace() {
        Workspace suspended = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                "personal-" + UUID.randomUUID().toString().substring(0, 8)));
        memberships.createMembership(suspended, account, WorkspaceRole.MEMBER);
        lifecycle.suspendWorkspace(suspended.getWorkspaceSlug());

        assertThat(inTransaction(() -> authorization.captureApp(account, APP, suspended.getId())))
                .as("a suspended workspace")
                .isEqualTo(new Capture.Refused());
        assertThat(inTransaction(() -> authorization.captureApp(account, APP, Long.MAX_VALUE - workspaceId())))
                .as("no workspace")
                .isEqualTo(new Capture.Refused());
    }

    @Test
    void shouldRefuseAStampOnlyWhileItsWorkspaceIsSuspended() {
        ScopeStamp stamp = capture(workspaceId()).orElseThrow();
        long before = workspaceGeneration();

        lifecycle.suspendWorkspace(workspace.getWorkspaceSlug());

        assertThat(workspaceGeneration()).isEqualTo(before + 1);
        assertThat(current(stamp, APP)).isFalse();

        lifecycle.resumeWorkspace(workspace.getWorkspaceSlug());
        assertThat(workspaceGeneration()).as("a resume is no narrowing").isEqualTo(before + 1);
        assertThat(current(stamp, APP)).isTrue();
    }

    @Test
    void shouldKeepTheStampWhenAColleagueLeaves() {
        long colleague = account(Account.Status.ACTIVE);
        memberships.createMembership(workspace, colleague, WorkspaceRole.MEMBER);
        ScopeStamp stamp = capture(workspaceId()).orElseThrow();
        long before = workspaceGeneration();

        memberships.leave(workspaceId(), colleague);

        assertThat(workspaceGeneration()).isEqualTo(before + 1);
        assertThat(current(stamp, APP)).isTrue();
    }

    @Test
    void shouldRefuseTheStampOfAPersonWhoLeftAlsoAfterTheyJoinedAgain() {
        ScopeStamp stamp = capture(workspaceId()).orElseThrow();

        memberships.leave(workspaceId(), account);
        assertThat(current(stamp, APP)).as("they left").isFalse();

        owner.update(
                "UPDATE membership SET left_at = NULL WHERE workspace_id = ? AND account_id = ?",
                workspaceId(),
                account);
        assertThat(current(stamp, APP)).as("they joined again").isFalse();
        assertThat(current(capture(workspaceId()).orElseThrow(), APP)).isTrue();
    }

    @Test
    void shouldMakeEveryEarlierStampStaleWhenTheAccountIsBlockedAndUnblocked() {
        ScopeStamp personal = capture(null).orElseThrow();
        ScopeStamp inWorkspace = capture(workspaceId()).orElseThrow();
        long before = accountGeneration();

        accountService.adminSetStatus(account, Account.Status.BLOCKED, admin);

        assertThat(accountGeneration()).isEqualTo(before + 1);
        assertThat(current(personal, APP)).isFalse();
        assertThat(current(inWorkspace, APP)).isFalse();
        assertThat(capture(null)).isEmpty();

        accountService.adminSetStatus(account, Account.Status.ACTIVE, admin);
        assertThat(accountGeneration()).as("an unblock is no narrowing").isEqualTo(before + 1);
        assertThat(current(personal, APP)).as("an unblock does not revive it").isFalse();
        assertThat(current(inWorkspace, APP)).isFalse();
        assertThat(current(capture(null).orElseThrow(), APP)).isTrue();
    }

    /** The narrowing writer holds its guard first: the recheck does not wait, answers busy, and the retry refuses. */
    @Test
    void shouldAnswerBusyWithoutWaitingWhileALeaveHoldsTheWorkspace() throws Exception {
        ScopeStamp stamp = capture(workspaceId()).orElseThrow();
        var leaving = HeldTransaction.holdIn(transactions, jdbc, () -> memberships.leave(workspaceId(), account));

        assertThat(recheck(stamp, APP)).isEqualTo(Recheck.BUSY);
        assertThat(inTransaction(() -> authorization.captureApp(account, APP, workspaceId())))
                .isEqualTo(new Capture.Busy());
        leaving.commitAfter(CompletableFuture.completedFuture(null));

        assertThat(recheck(stamp, APP)).isEqualTo(Recheck.STALE);
        assertThat(inTransaction(() -> authorization.captureApp(account, APP, workspaceId())))
                .isEqualTo(new Capture.Refused());
    }

    @Test
    void shouldAnswerBusyWithoutWaitingWhileABlockHoldsTheAccount() throws Exception {
        ScopeStamp stamp = capture(null).orElseThrow();
        var blocking = HeldTransaction.holdIn(
                transactions, jdbc, () -> accountService.adminSetStatus(account, Account.Status.BLOCKED, admin));

        assertThat(recheck(stamp, APP)).isEqualTo(Recheck.BUSY);
        blocking.commitAfter(CompletableFuture.completedFuture(null));

        assertThat(recheck(stamp, APP)).isEqualTo(Recheck.STALE);
    }

    /**
     * An unrelated edit of the account row holds it as a status change does. The recheck reads the guard a bounded
     * number of times, counts one busy answer, and leaves its transaction usable. Busy is no refusal: once the edit
     * commits, the same stamp is current.
     */
    @Test
    void shouldReadAgainAndAnswerBusyWhileAnUnrelatedEditHoldsTheAccount() throws Exception {
        ScopeStamp stamp = capture(workspaceId()).orElseThrow();
        double recoveredBefore = busyCount("account", "recovered");
        double busyBefore = busyCount("account", "busy");
        var editing = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> fixtureRows.queryForList("SELECT id FROM account WHERE id = ? FOR NO KEY UPDATE", account));

        Recheck held = inTransaction(() -> {
            Recheck answer = authorization.recheck(stamp, APP);
            assertThat(fixtureRows.queryForObject("SELECT 1", Integer.class))
                    .as("a busy guard leaves the caller's transaction usable")
                    .isEqualTo(1);
            return answer;
        });
        editing.commitAfter(CompletableFuture.completedFuture(null));

        assertThat(held).isEqualTo(Recheck.BUSY);
        assertThat(busyCount("account", "recovered") - recoveredBefore).isZero();
        assertThat(busyCount("account", "busy") - busyBefore).isEqualTo(1);
        assertThat(recheck(stamp, APP)).isEqualTo(Recheck.CURRENT);
    }

    @Test
    void shouldAnswerBusyAtCaptureWhileAnUnrelatedEditHoldsTheWorkspace() throws Exception {
        double busyBefore = busyCount("workspace", "busy");
        var editing = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> fixtureRows.queryForList(
                        "SELECT id FROM workspace WHERE id = ? FOR NO KEY UPDATE", workspaceId()));

        assertThat(inTransaction(() -> authorization.captureApp(account, APP, workspaceId())))
                .isEqualTo(new Capture.Busy());
        editing.commitAfter(CompletableFuture.completedFuture(null));

        assertThat(busyCount("workspace", "busy") - busyBefore).isEqualTo(1);
        assertThat(capture(workspaceId())).isPresent();
    }

    /** The recheck holds its guard first: the writer waits until the recheck commits, and the next recheck refuses. */
    @Test
    void shouldHoldALeaveUntilTheRecheckCommits() throws Exception {
        ScopeStamp stamp = capture(workspaceId()).orElseThrow();
        long before = workspaceGeneration();
        var recheck = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> assertThat(authorization.recheck(stamp, APP)).isEqualTo(Recheck.CURRENT));

        var leave =
                CompletableFuture.runAsync(OrganizationJobs.capture(() -> memberships.leave(workspaceId(), account)));
        recheck.commitAfter(leave, () -> {
            assertThat(leave).as("the leave waits for the recheck").isNotDone();
            assertThat(workspaceGeneration()).isEqualTo(before);
        });
        leave.join();

        assertThat(workspaceGeneration()).isGreaterThan(before);
        assertThat(current(stamp, APP)).isFalse();
    }

    @Test
    void shouldHoldASuspensionUntilTheRecheckCommits() throws Exception {
        ScopeStamp stamp = capture(workspaceId()).orElseThrow();
        long before = workspaceGeneration();
        var recheck = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> assertThat(authorization.recheck(stamp, APP)).isEqualTo(Recheck.CURRENT));

        var suspend = CompletableFuture.runAsync(
                OrganizationJobs.capture(() -> lifecycle.suspendWorkspace(workspace.getWorkspaceSlug())));
        recheck.commitAfter(suspend, () -> assertThat(suspend).isNotDone());
        suspend.join();

        assertThat(workspaceGeneration()).isEqualTo(before + 1);
        assertThat(current(stamp, APP)).isFalse();
    }

    @Test
    void shouldHoldABlockUntilTheCaptureCommits() throws Exception {
        long before = accountGeneration();
        var captured = new CompletableFuture<ScopeStamp>();
        var capture = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> captured.complete(authorization
                        .captureApp(account, APP, workspaceId())
                        .stamped()
                        .orElseThrow()));

        var block = CompletableFuture.runAsync(
                OrganizationJobs.capture(() -> accountService.adminSetStatus(account, Account.Status.BLOCKED, admin)));
        capture.commitAfter(block, () -> {
            assertThat(block).as("the block waits for the capture").isNotDone();
            assertThat(accountGeneration()).isEqualTo(before);
        });
        block.join();

        assertThat(captured.join().accountGeneration()).isEqualTo(before);
        assertThat(accountGeneration()).isEqualTo(before + 1);
        assertThat(current(captured.join(), APP)).isFalse();
    }

    @Test
    void shouldHoldAMembershipWhileAnotherWriterEditsTheWorkspace() throws Exception {
        var editing = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> fixtureRows.queryForList(
                        "SELECT id FROM workspace WHERE id = ? FOR NO KEY UPDATE", workspaceId()));

        assertThat(holdMember()).isEqualTo(Recheck.CURRENT);
        editing.commitAfter(CompletableFuture.completedFuture(null));
    }

    @Test
    void shouldHoldAMembershipWhileTheMemberSkipsTheSetup(@Autowired MembershipRepository rows) throws Exception {
        var skipping = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> assertThat(rows.markOnboardingSeen(workspaceId(), account, 1))
                        .isOne());
        try {
            assertThat(holdMember()).isEqualTo(Recheck.CURRENT);
        } finally {
            skipping.commitAfter(CompletableFuture.completedFuture(null));
        }
    }

    /** A leave that has not committed is never read as a membership that holds. */
    @Test
    void shouldNotHoldAMembershipWhileALeaveIsOpen() throws Exception {
        assertThat(holdMember()).isEqualTo(Recheck.CURRENT);
        var leaving = HeldTransaction.holdIn(transactions, jdbc, this::leave);

        assertThat(holdMember()).isEqualTo(Recheck.BUSY);
        leaving.commitAfter(CompletableFuture.completedFuture(null));

        assertThat(holdMember()).isEqualTo(Recheck.STALE);
    }

    @Test
    void shouldHoldALeaveUntilTheHolderOfTheMembershipCommits() throws Exception {
        var holding = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> assertThat(authorization.holdMember(account, workspaceId(), OnBusy.FAIL_WORK))
                        .isEqualTo(Recheck.CURRENT));

        var leave =
                CompletableFuture.runAsync(OrganizationJobs.capture(() -> memberships.leave(workspaceId(), account)));
        holding.commitAfter(
                leave,
                () -> assertThat(leave).as("the leave waits for the holder").isNotDone());
        leave.join();

        assertThat(holdMember()).isEqualTo(Recheck.STALE);
    }

    /** The writer commits between two reads of one transaction: the later read sees what the writer stored. */
    @Test
    void shouldAnswerByWhatTheWriterStoredWhenItCommitsBetweenTwoReads() throws Exception {
        assertThat(holdMemberWhileAWriterCommits(() ->
                        fixtureRows.queryForList("SELECT id FROM workspace WHERE id = ? FOR UPDATE", workspaceId())))
                .isEqualTo(Recheck.CURRENT);
        assertThat(holdMemberWhileAWriterCommits(this::leave)).isEqualTo(Recheck.STALE);
    }

    /** The writer commits when the first guard reads busy, so the next read sees what it stored. */
    private Recheck holdMemberWhileAWriterCommits(Runnable write) {
        var writing = HeldTransaction.holdIn(transactions, jdbc, write);
        var committed = new AtomicBoolean();
        var watchedAccounts = mock(AccountGenerations.class);
        when(watchedAccounts.holdActive(account)).thenAnswer(invocation -> {
            var answer = accountGenerations.holdActive(account);
            if (answer instanceof Hold.Busy<Long> && committed.compareAndSet(false, true))
                writing.commitAfter(CompletableFuture.completedFuture(null));
            return answer;
        });
        var watchedMembers = mock(Members.class);
        when(watchedMembers.tryHold(workspaceId(), account)).thenAnswer(invocation -> {
            var answer = members.tryHold(workspaceId(), account);
            if (answer == WorkspaceLocks.Hold.BUSY && committed.compareAndSet(false, true))
                writing.commitAfter(CompletableFuture.completedFuture(null));
            return answer;
        });
        var reader = new LocalConversationAuthorization(watchedAccounts, workspaceGenerations, watchedMembers, meters);
        var answer = inTransaction(() -> reader.holdMember(account, workspaceId(), OnBusy.FAIL_WORK));
        assertThat(committed).as("the first read met the writer").isTrue();
        return answer;
    }

    /** A leave that has sent its write. Hibernate would send it only at the commit, so the row would not be locked. */
    private void leave() {
        memberships.leave(workspaceId(), account);
        membershipRows.flush();
    }

    private Recheck holdMember() {
        return inTransaction(() -> authorization.holdMember(account, workspaceId(), OnBusy.FAIL_WORK));
    }

    /** The stamp, if any. A busy answer fails the test: no writer holds a guard here. */
    private Optional<ScopeStamp> capture(@Nullable Long workWorkspaceId) {
        Capture captured = inTransaction(() -> authorization.captureApp(account, APP, workWorkspaceId));
        assertThat(captured).as("no writer holds a guard").isNotInstanceOf(Capture.Busy.class);
        return captured.stamped();
    }

    /** Whether the stamp is current. A busy answer fails the test: no writer holds a guard here. */
    private boolean current(ScopeStamp stamp, Audience audience) {
        Recheck answer = recheck(stamp, audience);
        assertThat(answer).as("no writer holds a guard").isNotEqualTo(Recheck.BUSY);
        return answer == Recheck.CURRENT;
    }

    private Recheck recheck(ScopeStamp stamp, Audience audience) {
        return inTransaction(() -> authorization.recheck(stamp, audience));
    }

    private double busyCount(String guard, String outcome) {
        return meters.get(ConversationMetrics.AUTHORITY_BUSY)
                .tag("guard", guard)
                .tag("outcome", outcome)
                .counter()
                .count();
    }

    private <T> T inTransaction(Supplier<T> work) {
        return Objects.requireNonNull(transactions.execute(status -> work.get()));
    }

    private long account(Account.Status status) {
        return Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Mentor asker", status))
                .getId());
    }

    private long workspaceId() {
        return Objects.requireNonNull(workspace.getId());
    }

    private long accountGeneration() {
        return Objects.requireNonNull(
                owner.queryForObject("SELECT authority_generation FROM account WHERE id = ?", Long.class, account));
    }

    private long workspaceGeneration() {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT authority_generation FROM workspace WHERE id = ?", Long.class, workspaceId()));
    }
}
