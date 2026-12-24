package de.tum.cit.aet.hephaestus.mentor.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountService;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionCompletion;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionTarget;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.connection.SlackConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.slack.connection.SlackOAuthClient;
import de.tum.cit.aet.hephaestus.mentor.slack.preferences.SlackPersonalContextService;
import de.tum.cit.aet.hephaestus.mentor.slack.preferences.SlackUserPreferencesService;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization.Capture;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization.Recheck;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorSourceEvidence;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.mentor.spi.VerifiedActor;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The Slack rows of the case table in MENTOR-AUTHORIZATION-DESIGN.md. Capture and recheck run as the application's
 * database role. The writers are the product's own: the OAuth completion that installs, reinstalls and rebinds, the
 * admin disconnect, the provider's revoke, the account's unlink and the membership's leave, raced on separate
 * PostgreSQL transactions. Only Slack's token exchange is a test double.
 */
@ResourceLock(value = "the grants of personal Slack context", mode = ResourceAccessMode.READ)
@ResourceLock(value = "instance.public.address", mode = ResourceAccessMode.READ)
class LocalMentorAuthorizationSlackIntegrationTest extends BaseIntegrationTest {
    private static final int PATIENCE_SECONDS = 20;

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
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ConnectionProblemRecorder recorder;

    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private ConnectionCompletion callbacks;

    @Autowired
    private SlackConnectionStrategy strategy;

    @Autowired
    private SlackOAuthClient slack;

    @Autowired
    private MentorSourceEvidence evidence;

    @Autowired
    private SlackPersonalContextService grants;

    @Autowired
    private SlackUserPreferencesService preferences;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
    private final String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    private final String team = "T" + suffix.toUpperCase(Locale.ROOT);
    private final String subject = "U" + suffix.toUpperCase(Locale.ROOT);
    private long account;
    private long identity;
    private Workspace workspace;
    private long connection;
    private Audience dm;
    private Binding binding;
    private VerifiedActor actor;

    @Autowired
    private PublicApiUrls publicApiUrls;

    @BeforeEach
    void setUp() {
        PublicAddressRows.belongTo(jdbc, publicApiUrls);
        account = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Slack asker")).getId());
        identity = link(account, subject, team);
        workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("mentor-" + suffix.substring(0, 8)));
        memberships.createMembership(workspace, account, WorkspaceRole.MEMBER);
        var pending = connections.saveAndFlush(
                new Connection(workspace.getId(), IntegrationKind.SLACK, new SlackConfig(null, null, null)));
        connection = Objects.requireNonNull(pending.getId());
        install("first-token-" + suffix);
        dm = new Audience(Transport.SLACK, connection, "D" + suffix, null);
        binding = new Binding(workspaceId(), connection, team);
        actor = new VerifiedActor(subject, account);
    }

    @AfterEach
    void forgetTheTokenExchange() {
        reset(slack);
    }

    @Test
    void shouldStampAVerifiedAskOnItsExactBindingAndOpenNoRequestForAnyOther() {
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();

        assertThat(stamp)
                .isEqualTo(new ScopeStamp(
                        account,
                        accountGeneration(),
                        ScopeStamp.NO_READER_POLICY,
                        ScopeStamp.NO_GRANT,
                        new AuthorityScope.Slack(workspaceId(), connection, storedGeneration(), subject)));
        assertThat(current(stamp, dm)).isTrue();

        long stranger = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Not a member")).getId());
        link(stranger, "U2" + suffix, team);
        Workspace other = workspaces.save(WorkspaceTestFixtures.activeWorkspace("other-" + suffix.substring(0, 8)));
        memberships.createMembership(other, account, WorkspaceRole.MEMBER);

        assertThat(capture(new VerifiedActor(subject, null), binding, dm))
                .as("unlinked")
                .isEmpty();
        assertThat(capture(new VerifiedActor("U9" + suffix, account), binding, dm))
                .as("another actor")
                .isEmpty();
        assertThat(capture(new VerifiedActor("U2" + suffix, stranger), binding, dm))
                .as("not a member")
                .isEmpty();
        assertThat(capture(actor, new Binding(workspaceId(), connection, "T9" + suffix), dm))
                .as("another team")
                .isEmpty();
        assertThat(capture(actor, new Binding(Objects.requireNonNull(other.getId()), connection, team), dm))
                .as("another workspace")
                .isEmpty();
        assertThat(capture(actor, new Binding(workspaceId(), Long.MAX_VALUE - connection, team), dm))
                .as("no guard")
                .isEmpty();
        assertThat(capture(actor, binding, new Audience(Transport.SLACK, connection + 1, "D" + suffix, null)))
                .as("another audience")
                .isEmpty();
        assertThat(capture(actor, binding, new Audience(Transport.APP, null, "thread-1", null)))
                .as("the app")
                .isEmpty();
    }

    /** An account that is not active captures nothing on its Slack binding, and an unblock does not revive a stamp. */
    @Test
    void shouldRefuseAnAccountThatIsNotActive() {
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();
        long admin = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Mentor admin")).getId());

        accountService.adminSetStatus(account, Account.Status.BLOCKED, admin);

        assertThat(capture(actor, binding, dm)).as("a blocked account").isEmpty();
        assertThat(current(stamp, dm)).isFalse();

        accountService.adminSetStatus(account, Account.Status.ACTIVE, admin);
        assertThat(current(stamp, dm)).as("an unblock does not revive it").isFalse();
        assertThat(current(capture(actor, binding, dm).orElseThrow(), dm)).isTrue();
    }

    /**
     * One connection through its life. A key rotation re-encrypts the same credential: it changes the ciphertext and
     * the key version, never the credential generation, so the stamp stays. A reinstall, a suspension, a revocation and
     * a disconnect each advance the generation, and no way back to the same team and channel revives a stamp.
     */
    @Test
    void shouldEndEveryStampWhenItsBindingChangesButNotWhenOnlyItsKeyRotates() {
        VerifiedActor colleague = colleague();
        ScopeStamp first = capture(actor, binding, dm).orElseThrow();
        long generation = storedGeneration();

        owner.update(
                "UPDATE connection SET credentials_encrypted = credentials_encrypted,"
                        + " credentials_key_version = coalesce(credentials_key_version, 0) + 1 WHERE id = ?",
                connection);

        assertThat(storedGeneration()).as("a key rotation").isEqualTo(generation);
        assertThat(current(first, dm)).as("a key rotation").isTrue();

        install("reinstalled-token-" + suffix);

        assertThat(connection().getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(storedBinding()).containsEntry("state", "ACTIVE").containsEntry("provider_team_id", team);
        assertThat(storedGeneration()).as("a reinstall").isGreaterThan(generation);
        assertThat(current(first, dm))
                .as("the same team and connection do not keep it after a reinstall")
                .isFalse();
        ScopeStamp reinstalled = capture(actor, binding, dm).orElseThrow();
        assertThat(current(reinstalled, dm)).as("a stamp after the reinstall").isTrue();
        ScopeStamp theirs = capture(colleague, binding, dm).orElseThrow();

        generation = storedGeneration();
        lifecycle.suspendWorkspace(workspace.getWorkspaceSlug());

        assertThat(storedGeneration()).as("a suspension").isEqualTo(generation + 1);
        assertThat(capture(actor, binding, dm)).as("a suspended workspace").isEmpty();
        lifecycle.resumeWorkspace(workspace.getWorkspaceSlug());
        assertThat(current(reinstalled, dm)).as("a resume does not revive it").isFalse();
        assertThat(current(theirs, dm))
                .as("a resume does not revive another person's")
                .isFalse();
        ScopeStamp resumed = capture(actor, binding, dm).orElseThrow();
        assertThat(current(resumed, dm)).as("a stamp after the resume").isTrue();

        generation = storedGeneration();
        ConnectionFixtures.end(connectionLifecycle, connection());

        assertThat(storedBinding()).as("a revocation").containsEntry("state", "DISCONNECTED");
        assertThat(storedGeneration()).as("a revocation").isGreaterThan(generation);
        assertThat(current(resumed, dm)).as("a revocation").isFalse();
        assertThat(capture(actor, binding, dm)).as("a revoked binding").isEmpty();
        install("rebound-token-" + suffix);
        assertThat(storedBinding()).containsEntry("state", "ACTIVE").containsEntry("provider_team_id", team);
        assertThat(current(resumed, dm))
                .as("the same team and channel do not revive it")
                .isFalse();
        ScopeStamp rebound = capture(actor, binding, dm).orElseThrow();
        assertThat(current(rebound, dm)).as("a stamp after the reconnection").isTrue();

        ConnectionFixtures.disconnect(connectionLifecycle, erasures, connection(), DISCONNECT, strategy);

        assertThat(storedBinding()).as("a disconnect").containsEntry("state", "DISCONNECTED");
        assertThat(current(rebound, dm)).as("a disconnect").isFalse();
        assertThat(capture(actor, binding, dm)).as("a disconnected binding").isEmpty();
    }

    /**
     * A and B share a connection. A's role narrows, A's membership ends, and A's identity is unlinked. Each refuses A
     * alone: A's stamp in flight fails, while B's holds, B captures and the binding generation does not move. A role
     * that narrows leaves A a member, which is all a Slack audience needs. A rejoin and a relink revive no old stamp.
     */
    @Test
    void shouldRefuseOnlyThePersonWhoseRoleMembershipOrSlackIdentityChanges() {
        owner.update(
                "UPDATE membership SET role = 'ADMIN' WHERE workspace_id = ? AND account_id = ?",
                workspaceId(),
                account);
        VerifiedActor colleague = colleague();
        ScopeStamp theirs = capture(colleague, binding, dm).orElseThrow();
        ScopeStamp administrator = capture(actor, binding, dm).orElseThrow();
        long bindingGeneration = storedGeneration();

        owner.update(
                "UPDATE membership SET role = 'MEMBER' WHERE workspace_id = ? AND account_id = ?",
                workspaceId(),
                account);

        assertThat(current(administrator, dm))
                .as("A's stamp from before the role narrowed")
                .isFalse();
        ScopeStamp member = capture(actor, binding, dm).orElseThrow();
        assertThat(current(member, dm)).as("A is still a member").isTrue();
        assertOnlyTheOtherPersonGoesOn("a narrower role", colleague, theirs, bindingGeneration);

        long workspaceBefore = workspaceGeneration();
        memberships.leave(workspaceId(), account);

        assertThat(workspaceGeneration()).isGreaterThan(workspaceBefore);
        assertThat(current(member, dm))
                .as("A's stamp in flight after the leave")
                .isFalse();
        assertThat(capture(actor, binding, dm))
                .as("A captures again after the leave")
                .isEmpty();
        assertOnlyTheOtherPersonGoesOn("a leave", colleague, theirs, bindingGeneration);

        memberships.createMembership(workspaces.findById(workspaceId()).orElseThrow(), account, WorkspaceRole.MEMBER);
        assertThat(current(member, dm)).as("a rejoin does not revive it").isFalse();
        ScopeStamp rejoined = capture(actor, binding, dm).orElseThrow();
        assertThat(current(rejoined, dm)).as("a new stamp after the rejoin").isTrue();

        long before = accountGeneration();
        accountService.unlinkIdentity(account, identity);

        assertThat(accountGeneration()).isEqualTo(before + 1);
        assertThat(current(rejoined, dm))
                .as("A's stamp in flight after the unlink")
                .isFalse();
        assertThat(capture(actor, binding, dm))
                .as("A captures again after the unlink")
                .isEmpty();
        assertOnlyTheOtherPersonGoesOn("an unlink", colleague, theirs, bindingGeneration);

        owner.update("UPDATE identity SET disabled_at = NULL WHERE id = ?", identity);
        assertThat(current(rejoined, dm)).as("a relink does not revive it").isFalse();
        assertThat(current(capture(actor, binding, dm).orElseThrow(), dm))
                .as("a new stamp after the relink")
                .isTrue();
    }

    private void assertOnlyTheOtherPersonGoesOn(
            String change, VerifiedActor colleague, ScopeStamp theirs, long bindingGeneration) {
        assertThat(storedGeneration()).as("%s is no binding change", change).isEqualTo(bindingGeneration);
        assertThat(current(theirs, dm)).as("B's stamp after %s", change).isTrue();
        assertThat(current(capture(colleague, binding, dm).orElseThrow(), dm))
                .as("B captures after %s", change)
                .isTrue();
    }

    /**
     * The revocation holds the guard first: neither capture nor recheck waits, both answer busy, and the retry refuses.
     */
    @Test
    void shouldAnswerBusyWithoutWaitingWhileARevocationHoldsTheGuard() throws Exception {
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();
        var revoking = HeldTransaction.holdIn(
                transactions, jdbc, () -> ConnectionFixtures.end(connectionLifecycle, connection()));

        assertThat(inTransaction(() -> authorization.recheck(stamp, dm))).isEqualTo(Recheck.BUSY);
        assertThat(inTransaction(() -> authorization.captureSlack(actor, binding, dm)))
                .isEqualTo(new Capture.Busy());
        revoking.commitAfter(CompletableFuture.completedFuture(null));

        assertThat(current(stamp, dm)).isFalse();
        assertThat(capture(actor, binding, dm)).isEmpty();
    }

    /**
     * A disconnect beside a dispatch fence that holds the guard (#5545). The fence takes the guard, then the stored
     * message. The disconnect takes the guard before it erases that message, so it waits, and the fence reads the
     * message and commits. A disconnect that erased first would hold the message while it waited for the guard, and
     * the fence's read would deadlock with it.
     */
    @Test
    void shouldMakeADisconnectWaitForAFenceThatHoldsTheGuard() throws Exception {
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();
        String ts = storedMessage();
        var holder = new CompletableFuture<Integer>();
        var release = new CountDownLatch(1);
        var fence = CompletableFuture.supplyAsync(
                () -> transactions.execute(status -> {
                    assertThat(authorization.recheck(stamp, dm)).isEqualTo(Recheck.CURRENT);
                    holder.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                    awaitQuietly(release);
                    return evidence.deleted(workspaceId(), channel(), ts);
                }),
                Thread::startVirtualThread);
        int fencePid = holder.get(PATIENCE_SECONDS, TimeUnit.SECONDS);

        var disconnect = CompletableFuture.runAsync(
                () -> ConnectionFixtures.disconnect(connectionLifecycle, erasures, connection(), DISCONNECT, strategy),
                Thread::startVirtualThread);
        try {
            Awaitility.await()
                    .atMost(PATIENCE_SECONDS, TimeUnit.SECONDS)
                    .until(() -> disconnect.isDone() || blocks(fencePid));
            assertThat(disconnect)
                    .as("the disconnect waits for the fence's guard")
                    .isNotDone();
        } finally {
            release.countDown();
        }

        assertThat(fence.get(PATIENCE_SECONDS, TimeUnit.SECONDS))
                .as("the fence reads the message")
                .isFalse();
        disconnect.get(PATIENCE_SECONDS, TimeUnit.SECONDS);
        assertThat(current(stamp, dm)).isFalse();
        assertThat(storedMessages()).as("the disconnect erased the message").isZero();
    }

    /** The recheck holds the guard first: the revocation waits for its commit, then the next recheck refuses. */
    @Test
    void shouldHoldARevocationUntilTheRecheckCommits() throws Exception {
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();
        long before = storedGeneration();
        var recheck = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> assertThat(authorization.recheck(stamp, dm)).isEqualTo(Recheck.CURRENT));

        var revoke = CompletableFuture.runAsync(
                () -> ConnectionFixtures.end(connectionLifecycle, connection()), Thread::startVirtualThread);
        recheck.commitAfter(revoke, () -> {
            assertThat(revoke).as("the revocation waits for the recheck").isNotDone();
            assertThat(storedGeneration()).isEqualTo(before);
        });
        revoke.join();

        assertThat(storedGeneration()).isGreaterThan(before);
        assertThat(current(stamp, dm)).isFalse();
    }

    @Test
    void shouldHoldAnUnlinkUntilTheCaptureCommits() throws Exception {
        long before = accountGeneration();
        var captured = new CompletableFuture<ScopeStamp>();
        var capture = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> captured.complete(
                        authorization.captureSlack(actor, binding, dm).stamped().orElseThrow()));

        var unlink = CompletableFuture.runAsync(
                () -> accountService.unlinkIdentity(account, identity), Thread::startVirtualThread);
        capture.commitAfter(
                unlink,
                () -> assertThat(unlink).as("the unlink waits for the capture").isNotDone());
        unlink.join();

        assertThat(captured.join().accountGeneration()).isEqualTo(before);
        assertThat(current(captured.join(), dm)).isFalse();
    }

    /**
     * Three writers hold the guard in turn, and each time the recheck answers busy at once. After a receive transaction
     * that captured under its own lock, and after a health report that wrote the row, the stamp is current again. After
     * a disconnect it is not, and the stored message that a fence would read is gone.
     */
    @Test
    void shouldAnswerBusyBesideADeliveryAHealthReportAndADisconnectThatHoldTheGuard() throws Exception {
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();
        long before = storedGeneration();
        storedMessage();

        var receiver = HeldTransaction.holdIn(transactions, jdbc, () -> {
            jdbc.queryForList("SELECT id FROM connection WHERE id = ? FOR UPDATE", Long.class, connection);
            assertThat(authorization.captureSlack(actor, binding, dm)).isInstanceOf(Capture.Stamped.class);
        });
        try {
            assertThat(recheck(stamp)).as("beside a delivery").isEqualTo(Recheck.BUSY);
            assertThat(inTransaction(() -> authorization.captureSlack(actor, binding, dm)))
                    .as("beside a delivery")
                    .isEqualTo(new Capture.Busy());
        } finally {
            receiver.commitAfter(CompletableFuture.completedFuture(null));
        }
        assertThat(current(stamp, dm)).as("after the delivery").isTrue();

        var report = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> recorder.report(connection, workspaceId(), ConnectionProblemType.CREDENTIAL_REFUSED, false));
        try {
            assertThat(recheck(stamp)).as("beside a health report").isEqualTo(Recheck.BUSY);
        } finally {
            report.commitAfter(CompletableFuture.completedFuture(null));
        }
        assertThat(storedGeneration()).as("after the health report").isEqualTo(before);
        assertThat(current(stamp, dm)).as("after the health report").isTrue();

        var disconnecting = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> ConnectionFixtures.disconnect(connectionLifecycle, erasures, connection(), DISCONNECT, strategy));
        try {
            assertThat(recheck(stamp)).as("beside a disconnect").isEqualTo(Recheck.BUSY);
        } finally {
            disconnecting.commitAfter(CompletableFuture.completedFuture(null));
        }
        assertThat(current(stamp, dm)).as("after the disconnect").isFalse();
        assertThat(storedMessages()).as("after the disconnect").isZero();
    }

    /** A session that loaded the connection before the suspension cannot write its old generation back. */
    @Test
    void shouldKeepTheGenerationOfASuspensionWhenAnEarlierReadOfTheConnectionIsWritten() {
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();
        long before = storedGeneration();
        Connection earlier = connection();

        lifecycle.suspendWorkspace(workspace.getWorkspaceSlug());
        earlier.setDisplayName("Renamed");
        connections.saveAndFlush(earlier);
        lifecycle.resumeWorkspace(workspace.getWorkspaceSlug());

        assertThat(storedGeneration()).isEqualTo(before + 1);
        assertThat(current(stamp, dm)).isFalse();
    }

    /** A channel message in the Slack store of this workspace, which a disconnect erases. Its timestamp. */
    private String storedMessage() {
        String ts = "1700000000." + suffix.substring(0, 6);
        owner.update(
                "INSERT INTO slack_message (workspace_id, slack_team_id, slack_channel_id, slack_ts, text, ingested_at)"
                        + " VALUES (?, ?, ?, ?, 'stored question', now())",
                workspaceId(),
                team,
                channel(),
                ts);
        return ts;
    }

    private int storedMessages() {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT count(*) FROM slack_message WHERE workspace_id = ?", Integer.class, workspaceId()));
    }

    private String channel() {
        return "C" + suffix.toUpperCase(Locale.ROOT);
    }

    /** Whether a PostgreSQL backend waits for {@code pid}. */
    private boolean blocks(int pid) {
        jdbc.execute("SELECT pg_stat_clear_snapshot()");
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                Boolean.class,
                pid));
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            assertThat(latch.await(PATIENCE_SECONDS, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    /**
     * Grant cases 1, 6, 9 and 21: an active grant puts its generation in the stamp of a question in the asker's DM, read
     * after every other guard. A channel never receives it, also when the audience changes after the capture. The
     * owner's revocation ends the grant, not the request, and a new question opens on the default list. A grant given
     * again has a higher generation, which only a new stamp has.
     */
    @Test
    void shouldStampTheGrantInADirectMessageOnlyUntilItsOwnerRevokesIt() {
        grantPersonalContext();
        var shared = new Audience(Transport.SLACK, connection, channel(), null);
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();

        assertThat(stamp.consentEpoch()).as("a direct message").isEqualTo(grantGeneration());
        assertThat(capture(actor, binding, shared).orElseThrow().consentEpoch())
                .as("a channel")
                .isEqualTo(ScopeStamp.NO_GRANT);
        assertThat(recheck(stamp)).isEqualTo(Recheck.CURRENT);
        assertThat(inTransaction(() -> authorization.recheck(stamp, shared)))
                .as("a direct message's stamp in a channel")
                .isEqualTo(Recheck.GRANT_ENDED);
        assertThat(recheck(stamp)).isEqualTo(Recheck.CURRENT);

        grants.revoke(workspaceId(), account);

        assertThat(recheck(stamp)).as("after the revocation").isEqualTo(Recheck.GRANT_ENDED);
        assertThat(capture(actor, binding, dm).orElseThrow().consentEpoch())
                .as("a new question after the revocation")
                .isEqualTo(ScopeStamp.NO_GRANT);

        grantPersonalContext();

        assertThat(grantGeneration()).isGreaterThan(stamp.consentEpoch());
        assertThat(recheck(stamp)).as("after a grant again").isEqualTo(Recheck.GRANT_ENDED);
        assertThat(capture(actor, binding, dm).orElseThrow().consentEpoch())
                .as("a new question after a grant again")
                .isEqualTo(grantGeneration());
    }

    /**
     * Grant cases 7 and 8. A recheck holds the grant first, so the revocation waits for its commit. While a revocation
     * is uncommitted, capture and recheck answer busy, never the old generation.
     */
    @Test
    void shouldLetARevocationOfTheGrantWaitForARecheckAndAnswerBusyBesideIt() throws Exception {
        grantPersonalContext();
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();
        var reader = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> assertThat(authorization.recheck(stamp, dm)).isEqualTo(Recheck.CURRENT));

        var revoke =
                CompletableFuture.runAsync(() -> grants.revoke(workspaceId(), account), Thread::startVirtualThread);
        reader.commitAfter(
                revoke,
                () -> assertThat(revoke)
                        .as("the revocation waits for the recheck")
                        .isNotDone());
        revoke.join();
        assertThat(recheck(stamp)).as("after the first revocation").isEqualTo(Recheck.GRANT_ENDED);

        grantPersonalContext();
        ScopeStamp again = capture(actor, binding, dm).orElseThrow();
        assertThat(recheck(again)).as("the grant given again").isEqualTo(Recheck.CURRENT);
        var revoking = HeldTransaction.holdIn(transactions, jdbc, () -> grants.revoke(workspaceId(), account));
        try {
            assertThat(recheck(again)).isEqualTo(Recheck.BUSY);
            assertThat(inTransaction(() -> authorization.captureSlack(actor, binding, dm)))
                    .isEqualTo(new Capture.Busy());
        } finally {
            revoking.commitAfter(CompletableFuture.completedFuture(null));
        }
        assertThat(recheck(again)).as("after the second revocation").isEqualTo(Recheck.GRANT_ENDED);
    }

    /**
     * Grant cases 14 and 15: a leave and an unlink refuse the asker before the grant is read, and revoke the grant in
     * their transaction. After a rejoin or a relink, the grant stays revoked, so a new question opens on the default
     * list.
     */
    @Test
    void shouldRefuseALeaverAndAnUnlinkedAskerAndOpenTheDefaultListAfterTheirReturn() {
        grantPersonalContext();
        ScopeStamp left = capture(actor, binding, dm).orElseThrow();
        assertThat(left.consentEpoch()).isEqualTo(grantGeneration());

        memberships.leave(workspaceId(), account);

        assertThat(grantRevoked()).as("after the leave").isTrue();
        assertThat(recheck(left)).as("after the leave").isEqualTo(Recheck.STALE);
        memberships.createMembership(workspaces.findById(workspaceId()).orElseThrow(), account, WorkspaceRole.MEMBER);
        assertThat(recheck(left)).as("a rejoin does not revive it").isEqualTo(Recheck.STALE);
        assertThat(capture(actor, binding, dm).orElseThrow().consentEpoch())
                .as("a new question after the rejoin")
                .isEqualTo(ScopeStamp.NO_GRANT);

        grantPersonalContext();
        ScopeStamp unlinked = capture(actor, binding, dm).orElseThrow();
        assertThat(unlinked.consentEpoch()).isEqualTo(grantGeneration());

        accountService.unlinkIdentity(account, identity);

        assertThat(grantRevoked()).as("after the unlink").isTrue();
        assertThat(recheck(unlinked)).as("after the unlink").isEqualTo(Recheck.STALE);
        link(account, subject, team);
        assertThat(recheck(unlinked)).as("a relink does not revive it").isEqualTo(Recheck.STALE);
        assertThat(capture(actor, binding, dm).orElseThrow().consentEpoch())
                .as("a new question after the relink")
                .isEqualTo(ScopeStamp.NO_GRANT);
    }

    /** The stamp, if any. A busy answer fails the test: no writer holds a guard here. */
    private Optional<ScopeStamp> capture(VerifiedActor who, Binding where, Audience audience) {
        Capture captured = inTransaction(() -> authorization.captureSlack(who, where, audience));
        assertThat(captured).as("no writer holds a guard").isNotInstanceOf(Capture.Busy.class);
        return captured.stamped();
    }

    /** Whether the stamp is current. A busy answer fails the test: no writer holds a guard here. */
    private boolean current(ScopeStamp stamp, Audience audience) {
        Recheck answer = inTransaction(() -> authorization.recheck(stamp, audience));
        assertThat(answer).as("no writer holds a guard").isNotEqualTo(Recheck.BUSY);
        return answer == Recheck.CURRENT;
    }

    /** The recheck's answer, busy included. */
    private Recheck recheck(ScopeStamp stamp) {
        return inTransaction(() -> authorization.recheck(stamp, dm));
    }

    private void grantPersonalContext() {
        var displayed = preferences.forWorkspace(account, workspace.getWorkspaceSlug());
        grants.grant(workspaceId(), account, 1, Objects.requireNonNull(displayed.bindingRevision()));
    }

    private long grantGeneration() {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT generation FROM slack_personal_context_grant WHERE account_id = ? AND connection_id = ?",
                Long.class,
                account,
                connection));
    }

    private boolean grantRevoked() {
        return Boolean.TRUE.equals(owner.queryForObject(
                "SELECT revoked_at IS NOT NULL FROM slack_personal_context_grant WHERE account_id = ? AND connection_id = ?",
                Boolean.class,
                account,
                connection));
    }

    private <T> T inTransaction(Supplier<T> work) {
        return Objects.requireNonNull(transactions.execute(status -> work.get()));
    }

    private long link(long to, String slackUser, String slackTeam) {
        IdentityProvider slack =
                IdentityProviderFixtures.provider(providers, IdentityProviderType.SLACK, "https://slack.com");
        Identity link = new Identity();
        link.setAccount(accounts.findById(to).orElseThrow());
        link.setProviderId(Objects.requireNonNull(slack.getId()));
        link.setProviderUserKey(slackUser);
        link.setProviderTeamId(slackTeam);
        link.setLinkedVia(Identity.LinkedVia.MANUAL);
        return Objects.requireNonNull(identities.saveAndFlush(link).getId());
    }

    /**
     * Completes a Slack OAuth flow for this connection through the server's own callback service. The first call
     * installs it, a call on the active connection reinstalls it with a new token, and a call after a revoke rebinds it.
     */
    private void install(String token) {
        when(slack.exchangeCode(anyString(), anyString()))
                .thenReturn(new SlackOAuthClient.OAuthV2Access(
                        true, null, token, new SlackOAuthClient.OAuthV2Access.Team(team, "Team"), null, null, "U-BOT"));
        when(slack.botIdentity(token)).thenReturn(new SlackOAuthClient.BotIdentity(true, team, "U-BOT", null));
        Connection current = connection();
        var completed = strategy.finalizeConnect(ConnectionTarget.of(current.toRef()), Map.of("code", "code-" + token));
        assertThat(completed).isInstanceOf(ConnectFinalization.Completed.class);
        callbacks.completeConnection(current, (ConnectFinalization.Completed) completed, installer());
    }

    /** The member who asks administers nothing, so someone else connects Slack for the workspace. */
    private long installer() {
        var installer = new Account("Slack installer");
        installer.setAppRole(Account.AppRole.APP_ADMIN);
        return Objects.requireNonNull(accounts.saveAndFlush(installer).getId());
    }

    /** B: a second person linked in the same team and a member of the same workspace, asking on the same binding. */
    private VerifiedActor colleague() {
        long colleague = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Colleague")).getId());
        link(colleague, "U3" + suffix, team);
        memberships.createMembership(workspace, colleague, WorkspaceRole.MEMBER);
        return new VerifiedActor("U3" + suffix, colleague);
    }

    private Connection connection() {
        return connections.findById(connection).orElseThrow();
    }

    private static final ConnectionLifecycle.Cause DISCONNECT =
            new ConnectionLifecycle.Cause("DISCONNECT", "SYSTEM", null, null, "Mentor authorization test");

    private long workspaceId() {
        return Objects.requireNonNull(workspace.getId());
    }

    private Map<String, @Nullable Object> storedBinding() {
        return owner.queryForMap("SELECT state, provider_team_id FROM connection WHERE id = ?", connection);
    }

    private long storedGeneration() {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT authorization_generation FROM connection WHERE id = ?", Long.class, connection));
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
