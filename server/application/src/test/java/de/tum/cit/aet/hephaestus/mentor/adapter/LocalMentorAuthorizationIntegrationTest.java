package de.tum.cit.aet.hephaestus.mentor.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.auth.AccountService;
import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.mentor.spi.VerifiedActor;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The app rows of the case table in MENTOR-AUTHORIZATION-DESIGN.md. Capture and recheck run as the application's
 * database role, each in its own transaction; the writers are the ones that narrow authority in the product, raced on
 * separate PostgreSQL transactions.
 */
class LocalMentorAuthorizationIntegrationTest extends BaseIntegrationTest {
    private static final Audience APP = new Audience(Transport.APP, null, "thread-1", null);

    @Autowired
    private MentorAuthorization authorization;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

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

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
    private long account;
    private long admin;
    private Workspace workspace;

    @BeforeEach
    void setUp() {
        account = account(Account.Status.ACTIVE);
        admin = account(Account.Status.ACTIVE);
        workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                "mentor-" + UUID.randomUUID().toString().substring(0, 8)));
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
                .isEmpty();
        assertThat(inTransaction(() -> authorization.captureApp(account, connected, workspaceId())))
                .isEmpty();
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
                    .isEmpty();
        }
    }

    /** The audience rows (another workspace, a stale membership, a guest) are in MentorAudienceProofIntegrationTest. */
    @Test
    void shouldRefuseASuspendedOrMissingWorkspace() {
        Workspace suspended = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                "mentor-" + UUID.randomUUID().toString().substring(0, 8)));
        memberships.createMembership(suspended, account, WorkspaceRole.MEMBER);
        lifecycle.suspendWorkspace(suspended.getWorkspaceSlug());

        assertThat(inTransaction(() -> authorization.captureApp(account, APP, suspended.getId())))
                .as("a suspended workspace")
                .isEmpty();
        assertThat(inTransaction(() -> authorization.captureApp(account, APP, Long.MAX_VALUE - workspaceId())))
                .as("no workspace")
                .isEmpty();
    }

    @Test
    void shouldMakeAnEarlierStampStaleWhenTheWorkspaceIsSuspendedAndResumed() {
        ScopeStamp stamp = capture(workspaceId()).orElseThrow();
        long before = workspaceGeneration();

        lifecycle.suspendWorkspace(workspace.getWorkspaceSlug());

        assertThat(workspaceGeneration()).isEqualTo(before + 1);
        assertThat(current(stamp, APP)).isFalse();

        lifecycle.resumeWorkspace(workspace.getWorkspaceSlug());
        assertThat(workspaceGeneration()).as("a resume is no narrowing").isEqualTo(before + 1);
        assertThat(current(stamp, APP)).as("a resume does not revive it").isFalse();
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

    /** No grant record exists yet, so an item that depends on a grant is denied. */
    @Test
    void shouldRefuseAStampThatDependsOnAGrant() {
        ScopeStamp stamp = capture(null).orElseThrow();
        var granted =
                new ScopeStamp(stamp.accountId(), stamp.accountGeneration(), stamp.readerEpoch(), 1, stamp.authority());

        assertThat(current(granted, APP)).isFalse();
    }

    /** The Slack scope has no binding guard yet: it captures nothing and no Slack stamp is current. */
    @Test
    void shouldAdmitNoSlackScopeBeforeItsBindingGuardExists() {
        var slack = new Audience(Transport.SLACK, 7L, "D1", null);
        var stamp = new ScopeStamp(
                account,
                accountGeneration(),
                ScopeStamp.NO_READER_POLICY,
                ScopeStamp.NO_GRANT,
                new AuthorityScope.Slack(workspaceId(), workspaceGeneration(), 7, 0, "U1"));

        assertThat(inTransaction(() -> authorization.captureSlack(
                        new VerifiedActor("U1", account), new Binding(workspaceId(), 7, "T1"), slack)))
                .isEmpty();
        assertThat(current(stamp, slack)).isFalse();
    }

    /** The narrowing writer holds its guard first: the recheck does not wait, fails, and the retry refuses. */
    @Test
    void shouldFailTheRecheckWithoutWaitingWhileALeaveHoldsTheWorkspace() throws Exception {
        ScopeStamp stamp = capture(workspaceId()).orElseThrow();
        var leaving = HeldTransaction.holdIn(transactions, jdbc, () -> memberships.leave(workspaceId(), account));

        assertThatThrownBy(() -> current(stamp, APP)).isInstanceOf(PessimisticLockingFailureException.class);
        assertThatThrownBy(() -> capture(workspaceId())).isInstanceOf(PessimisticLockingFailureException.class);
        leaving.commitAfter(CompletableFuture.completedFuture(null));

        assertThat(current(stamp, APP)).isFalse();
        assertThat(capture(workspaceId())).isEmpty();
    }

    @Test
    void shouldFailTheRecheckWithoutWaitingWhileABlockHoldsTheAccount() throws Exception {
        ScopeStamp stamp = capture(null).orElseThrow();
        var blocking = HeldTransaction.holdIn(
                transactions, jdbc, () -> accountService.adminSetStatus(account, Account.Status.BLOCKED, admin));

        assertThatThrownBy(() -> current(stamp, APP)).isInstanceOf(PessimisticLockingFailureException.class);
        blocking.commitAfter(CompletableFuture.completedFuture(null));

        assertThat(current(stamp, APP)).isFalse();
    }

    /** The recheck holds its guard first: the writer waits until the recheck commits, and the next recheck refuses. */
    @Test
    void shouldHoldALeaveUntilTheRecheckCommits() throws Exception {
        ScopeStamp stamp = capture(workspaceId()).orElseThrow();
        long before = workspaceGeneration();
        var recheck = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> assertThat(authorization.isCurrent(stamp, APP)).isTrue());

        var leave = CompletableFuture.runAsync(() -> memberships.leave(workspaceId(), account));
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
                () -> assertThat(authorization.isCurrent(stamp, APP)).isTrue());

        var suspend = CompletableFuture.runAsync(() -> lifecycle.suspendWorkspace(workspace.getWorkspaceSlug()));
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
                () -> captured.complete(
                        authorization.captureApp(account, APP, workspaceId()).orElseThrow()));

        var block =
                CompletableFuture.runAsync(() -> accountService.adminSetStatus(account, Account.Status.BLOCKED, admin));
        capture.commitAfter(block, () -> {
            assertThat(block).as("the block waits for the capture").isNotDone();
            assertThat(accountGeneration()).isEqualTo(before);
        });
        block.join();

        assertThat(captured.join().accountGeneration()).isEqualTo(before);
        assertThat(accountGeneration()).isEqualTo(before + 1);
        assertThat(current(captured.join(), APP)).isFalse();
    }

    private Optional<ScopeStamp> capture(@Nullable Long workWorkspaceId) {
        return inTransaction(() -> authorization.captureApp(account, APP, workWorkspaceId));
    }

    private boolean current(ScopeStamp stamp, Audience audience) {
        return inTransaction(() -> authorization.isCurrent(stamp, audience));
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
