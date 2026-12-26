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
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The Slack rows of the case table in MENTOR-AUTHORIZATION-DESIGN.md. Capture and recheck run as the application's
 * database role. The writers are the product's own: the OAuth completion that installs, reinstalls and rebinds, the
 * admin disconnect, the provider's revoke, the account's unlink and the membership's leave, raced on separate
 * PostgreSQL transactions. Only Slack's token exchange is a test double.
 */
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
    void shouldStampTheLocalGenerationsWhenALinkedActorAsksOnItsExactBinding() {
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();

        assertThat(stamp)
                .isEqualTo(new ScopeStamp(
                        account,
                        accountGeneration(),
                        ScopeStamp.NO_READER_POLICY,
                        ScopeStamp.NO_GRANT,
                        new AuthorityScope.Slack(workspaceId(), connection, storedGeneration(), subject)));
        assertThat(current(stamp, dm)).isTrue();
    }

    @Test
    void shouldOpenNoRequestWhenTheActorTeamWorkspaceBindingOrAudienceIsNotTheVerifiedOne() {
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

    @Test
    void shouldMakeAnEarlierStampStaleWhenTheConnectionIsRevokedAndReconnected() {
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();
        long before = storedGeneration();

        ConnectionFixtures.end(connectionLifecycle, connection());

        assertThat(storedBinding()).containsEntry("state", "DISCONNECTED");
        assertThat(storedGeneration()).isGreaterThan(before);
        assertThat(current(stamp, dm)).isFalse();
        assertThat(capture(actor, binding, dm)).as("a revoked binding").isEmpty();

        install("rebound-token-" + suffix);
        assertThat(storedBinding()).containsEntry("state", "ACTIVE").containsEntry("provider_team_id", team);
        assertThat(current(stamp, dm))
                .as("the same team and channel do not revive it")
                .isFalse();
        assertThat(current(capture(actor, binding, dm).orElseThrow(), dm)).isTrue();
    }

    /** A reinstall on the active connection gives it a new token: the earlier stamp fails, a new one holds. */
    @Test
    void shouldMakeAStampFromBeforeAReinstallStaleAndAdmitOneAfterIt() {
        ScopeStamp before = capture(actor, binding, dm).orElseThrow();
        long generation = storedGeneration();

        install("reinstalled-token-" + suffix);

        assertThat(connection().getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(storedBinding()).containsEntry("state", "ACTIVE").containsEntry("provider_team_id", team);
        assertThat(storedGeneration()).isGreaterThan(generation);
        assertThat(current(before, dm))
                .as("the same team and connection do not keep it")
                .isFalse();
        ScopeStamp after = capture(actor, binding, dm).orElseThrow();
        assertThat(current(after, dm)).isTrue();
    }

    @Test
    void shouldMakeAStampFromBeforeADisconnectStale() {
        ScopeStamp before = capture(actor, binding, dm).orElseThrow();

        ConnectionFixtures.disconnect(connectionLifecycle, erasures, connection(), DISCONNECT, strategy);

        assertThat(storedBinding()).containsEntry("state", "DISCONNECTED");
        assertThat(current(before, dm)).isFalse();
        assertThat(capture(actor, binding, dm)).isEmpty();
    }

    /**
     * A key rotation re-encrypts the same credential: it changes the ciphertext and the key version, never the
     * credential generation, so the binding and its stamps stay.
     */
    @Test
    void shouldKeepTheStampWhenTheEncryptionKeyRotates() {
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();
        long before = storedGeneration();

        owner.update(
                "UPDATE connection SET credentials_encrypted = credentials_encrypted,"
                        + " credentials_key_version = coalesce(credentials_key_version, 0) + 1 WHERE id = ?",
                connection);

        assertThat(storedGeneration()).isEqualTo(before);
        assertThat(current(stamp, dm)).isTrue();
    }

    /**
     * A's identity is unlinked on a connection that A and B share. Only A is refused, through A's account generation:
     * A's in-flight stamp fails and A captures nothing, while B's stamp holds and B captures. The binding generation
     * does not move. A relink of the same row does not revive A's old stamp.
     */
    @Test
    void shouldRefuseOnlyThePersonWhoseSlackIdentityIsUnlinked() {
        VerifiedActor colleague = colleague();
        ScopeStamp theirs = capture(colleague, binding, dm).orElseThrow();
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();
        long before = accountGeneration();
        long bindingGeneration = storedGeneration();

        accountService.unlinkIdentity(account, identity);

        assertThat(storedGeneration()).as("an unlink is no binding change").isEqualTo(bindingGeneration);
        assertThat(accountGeneration()).isEqualTo(before + 1);
        assertThat(current(stamp, dm)).as("A's in-flight stamp").isFalse();
        assertThat(capture(actor, binding, dm)).as("A captures again").isEmpty();
        assertThat(current(theirs, dm)).as("B's stamp").isTrue();
        assertThat(current(capture(colleague, binding, dm).orElseThrow(), dm))
                .as("B captures")
                .isTrue();

        owner.update("UPDATE identity SET disabled_at = NULL WHERE id = ?", identity);
        assertThat(current(stamp, dm)).as("a relink does not revive it").isFalse();
        assertThat(current(capture(actor, binding, dm).orElseThrow(), dm)).isTrue();
    }

    /**
     * A's membership ends on a connection that A and B share. The workspace generation rises for the workspace's other
     * work, but the Slack recheck does not compare it: only A is refused, and the binding generation does not move. A
     * rejoin does not revive A's old stamp.
     */
    @Test
    void shouldRefuseOnlyThePersonWhoseMembershipEnds() {
        VerifiedActor colleague = colleague();
        ScopeStamp theirs = capture(colleague, binding, dm).orElseThrow();
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();
        long workspaceBefore = workspaceGeneration();
        long bindingGeneration = storedGeneration();

        memberships.leave(workspaceId(), account);

        assertThat(workspaceGeneration()).isGreaterThan(workspaceBefore);
        assertThat(storedGeneration()).as("a leave is no binding change").isEqualTo(bindingGeneration);
        assertThat(current(stamp, dm)).as("A's in-flight stamp").isFalse();
        assertThat(capture(actor, binding, dm)).as("A captures again").isEmpty();
        assertThat(current(theirs, dm)).as("B's stamp").isTrue();
        assertThat(current(capture(colleague, binding, dm).orElseThrow(), dm))
                .as("B captures")
                .isTrue();

        memberships.createMembership(workspaces.findById(workspaceId()).orElseThrow(), account, WorkspaceRole.MEMBER);
        assertThat(current(stamp, dm)).as("a rejoin does not revive it").isFalse();
        assertThat(current(capture(actor, binding, dm).orElseThrow(), dm)).isTrue();
    }

    /**
     * A's role narrows but A stays a member, which is all a Slack audience needs: A's stamp from before the narrowing
     * fails and A can be admitted again; B and the binding are untouched.
     */
    @Test
    void shouldRefuseOnlyThePersonWhoseMembershipNarrows() {
        owner.update(
                "UPDATE membership SET role = 'ADMIN' WHERE workspace_id = ? AND account_id = ?",
                workspaceId(),
                account);
        VerifiedActor colleague = colleague();
        ScopeStamp theirs = capture(colleague, binding, dm).orElseThrow();
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();
        long bindingGeneration = storedGeneration();

        owner.update(
                "UPDATE membership SET role = 'MEMBER' WHERE workspace_id = ? AND account_id = ?",
                workspaceId(),
                account);

        assertThat(storedGeneration()).isEqualTo(bindingGeneration);
        assertThat(current(stamp, dm)).as("A's stamp from before").isFalse();
        assertThat(current(capture(actor, binding, dm).orElseThrow(), dm))
                .as("A is still a member")
                .isTrue();
        assertThat(current(theirs, dm)).as("B's stamp").isTrue();
    }

    /** The suspension of the GitHub App stops no answer, and the suspension by an admin still does. */
    @Test
    void shouldAnswerWhileGitHubSuspendsTheAppUntilAnAdminSuspendsTheWorkspace() {
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();
        var github =
                new Connection(workspaceId(), IntegrationKind.GITHUB, new GitHubAppConfig(System.nanoTime(), null));
        ConnectionFixtures.reachState(github, ConnectionState.ACTIVE);
        long githubId = Objects.requireNonNull(connections.saveAndFlush(github).getId());
        recorder.report(githubId, workspaceId(), ConnectionProblemType.PROVIDER_SUSPENDED, false);

        assertThat(current(stamp, dm)).isTrue();
        assertThat(capture(actor, binding, dm)).isPresent();

        lifecycle.suspendWorkspace(workspace.getWorkspaceSlug());
        assertThat(capture(actor, binding, dm)).isEmpty();
        recorder.report(githubId, workspaceId(), ConnectionProblemType.PROVIDER_SUSPENDED, true);
        assertThat(capture(actor, binding, dm))
                .as("the suspension by the admin lasts")
                .isEmpty();

        lifecycle.resumeWorkspace(workspace.getWorkspaceSlug());
        assertThat(capture(actor, binding, dm)).isPresent();
    }

    /** A suspension advances the binding generation, so a resume revives no Slack stamp. */
    @Test
    void shouldMakeEverySlackStampStaleWhenTheWorkspaceIsSuspendedAndResumed() {
        VerifiedActor colleague = colleague();
        ScopeStamp theirs = capture(colleague, binding, dm).orElseThrow();
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();
        long bindingGeneration = storedGeneration();

        lifecycle.suspendWorkspace(workspace.getWorkspaceSlug());

        assertThat(storedGeneration()).isEqualTo(bindingGeneration + 1);
        assertThat(capture(actor, binding, dm)).as("a suspended workspace").isEmpty();

        lifecycle.resumeWorkspace(workspace.getWorkspaceSlug());
        assertThat(current(stamp, dm)).as("a resume does not revive it").isFalse();
        assertThat(current(theirs, dm)).isFalse();
        assertThat(current(capture(actor, binding, dm).orElseThrow(), dm)).isTrue();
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
        var fence = CompletableFuture.supplyAsync(() -> transactions.execute(status -> {
            assertThat(authorization.recheck(stamp, dm)).isEqualTo(Recheck.CURRENT);
            holder.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
            awaitQuietly(release);
            return evidence.deleted(workspaceId(), channel(), ts);
        }));
        int fencePid = holder.get(PATIENCE_SECONDS, TimeUnit.SECONDS);

        var disconnect = CompletableFuture.runAsync(
                () -> ConnectionFixtures.disconnect(connectionLifecycle, erasures, connection(), DISCONNECT, strategy));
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

    /** A disconnect that holds the guard first: the fence answers busy at once and never reaches the stored message. */
    @Test
    void shouldAnswerBusyBesideADisconnectThatHoldsTheGuard() throws Exception {
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();
        storedMessage();
        var disconnecting = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> ConnectionFixtures.disconnect(connectionLifecycle, erasures, connection(), DISCONNECT, strategy));

        try {
            assertThat(inTransaction(() -> authorization.recheck(stamp, dm))).isEqualTo(Recheck.BUSY);
        } finally {
            disconnecting.commitAfter(CompletableFuture.completedFuture(null));
        }

        assertThat(current(stamp, dm)).isFalse();
        assertThat(storedMessages()).isZero();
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

        var revoke = CompletableFuture.runAsync(() -> ConnectionFixtures.end(connectionLifecycle, connection()));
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

        var unlink = CompletableFuture.runAsync(() -> accountService.unlinkIdentity(account, identity));
        capture.commitAfter(
                unlink,
                () -> assertThat(unlink).as("the unlink waits for the capture").isNotDone());
        unlink.join();

        assertThat(captured.join().accountGeneration()).isEqualTo(before);
        assertThat(current(captured.join(), dm)).isFalse();
    }

    /**
     * A receive transaction holds the connection while intake captures in it. Another capture and a recheck answer busy
     * beside it, never missing, and hold again after it.
     */
    @Test
    void shouldAnswerBusyBesideADeliveryThatCapturesUnderItsOwnLock() throws Exception {
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();
        var receiver = HeldTransaction.holdIn(transactions, jdbc, () -> {
            jdbc.queryForList("SELECT id FROM connection WHERE id = ? FOR UPDATE", Long.class, connection);
            assertThat(authorization.captureSlack(actor, binding, dm)).isInstanceOf(Capture.Stamped.class);
        });

        try {
            assertThat(recheck(stamp)).isEqualTo(Recheck.BUSY);
            assertThat(inTransaction(() -> authorization.captureSlack(actor, binding, dm)))
                    .isEqualTo(new Capture.Busy());
        } finally {
            receiver.commitAfter(CompletableFuture.completedFuture(null));
        }

        assertThat(current(stamp, dm)).isTrue();
    }

    /** A health report writes the row that the recheck reads: the recheck answers busy, and the stamp stays current. */
    @Test
    void shouldKeepTheStampWhenOnlyTheHealthOfTheConnectionChanges() throws Exception {
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();
        long before = storedGeneration();
        var report = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> recorder.report(connection, workspaceId(), ConnectionProblemType.CREDENTIAL_REFUSED, false));

        try {
            assertThat(recheck(stamp)).isEqualTo(Recheck.BUSY);
        } finally {
            report.commitAfter(CompletableFuture.completedFuture(null));
        }

        assertThat(storedGeneration()).isEqualTo(before);
        assertThat(current(stamp, dm)).isTrue();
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
     * Grant cases 1 and 21: an active grant puts its generation in the stamp of a question in the asker's DM, read after
     * every other guard. A channel never receives it.
     */
    @Test
    void shouldStampTheGrantGenerationInADirectMessageOnly() {
        grantPersonalContext();

        assertThat(capture(actor, binding, dm).orElseThrow().consentEpoch()).isEqualTo(grantGeneration());
        assertThat(capture(actor, binding, new Audience(Transport.SLACK, connection, channel(), null))
                        .orElseThrow()
                        .consentEpoch())
                .isEqualTo(ScopeStamp.NO_GRANT);
    }

    @Test
    void shouldRefuseThePersonalGrantWhenTheAudienceChangesAfterCapture() {
        grantPersonalContext();
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();
        var shared = new Audience(Transport.SLACK, connection, channel(), null);

        assertThat(recheck(stamp)).isEqualTo(Recheck.CURRENT);
        assertThat(inTransaction(() -> authorization.recheck(stamp, shared))).isEqualTo(Recheck.GRANT_ENDED);
        assertThat(recheck(stamp)).isEqualTo(Recheck.CURRENT);
    }

    /** Grant case 6: the owner's revocation ends the grant, not the request; a new question opens on the default list. */
    @Test
    void shouldEndTheGrantNotTheRequestWhenTheOwnerRevokes() {
        grantPersonalContext();
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();

        grants.revoke(workspaceId(), account);

        assertThat(recheck(stamp)).isEqualTo(Recheck.GRANT_ENDED);
        assertThat(capture(actor, binding, dm).orElseThrow().consentEpoch()).isEqualTo(ScopeStamp.NO_GRANT);
    }

    /** Grant case 7: a recheck holds the grant first, so the revocation waits for its commit. */
    @Test
    void shouldHoldARevocationOfTheGrantUntilTheRecheckCommits() throws Exception {
        grantPersonalContext();
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();
        var reader = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> assertThat(authorization.recheck(stamp, dm)).isEqualTo(Recheck.CURRENT));

        var revoke = CompletableFuture.runAsync(() -> grants.revoke(workspaceId(), account));
        reader.commitAfter(
                revoke,
                () -> assertThat(revoke)
                        .as("the revocation waits for the recheck")
                        .isNotDone());
        revoke.join();

        assertThat(recheck(stamp)).isEqualTo(Recheck.GRANT_ENDED);
    }

    /** Grant case 8: while a revocation is uncommitted, capture and recheck answer busy, never the old generation. */
    @Test
    void shouldAnswerBusyWhileARevocationOfTheGrantIsUncommitted() throws Exception {
        grantPersonalContext();
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();
        var revoking = HeldTransaction.holdIn(transactions, jdbc, () -> grants.revoke(workspaceId(), account));

        try {
            assertThat(recheck(stamp)).isEqualTo(Recheck.BUSY);
            assertThat(inTransaction(() -> authorization.captureSlack(actor, binding, dm)))
                    .isEqualTo(new Capture.Busy());
        } finally {
            revoking.commitAfter(CompletableFuture.completedFuture(null));
        }

        assertThat(recheck(stamp)).isEqualTo(Recheck.GRANT_ENDED);
    }

    /** Grant case 9: a grant given again has a higher generation; the old stamp's grant ended, and a new one has it. */
    @Test
    void shouldEndTheOldGrantAndStampTheNewGenerationAfterAGrantAgain() {
        grantPersonalContext();
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();
        grants.revoke(workspaceId(), account);

        grantPersonalContext();

        assertThat(grantGeneration()).isGreaterThan(stamp.consentEpoch());
        assertThat(recheck(stamp)).isEqualTo(Recheck.GRANT_ENDED);
        assertThat(capture(actor, binding, dm).orElseThrow().consentEpoch()).isEqualTo(grantGeneration());
    }

    /**
     * Grant case 14: a leave refuses the asker before the grant is read, and revokes the grant in its transaction. After
     * a rejoin, the grant stays revoked, so a new question opens on the default list.
     */
    @Test
    void shouldRefuseALeaverAndOpenTheDefaultListAfterARejoin() {
        grantPersonalContext();
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();

        memberships.leave(workspaceId(), account);

        assertThat(grantRevoked()).isTrue();
        assertThat(recheck(stamp)).isEqualTo(Recheck.STALE);
        memberships.createMembership(workspaces.findById(workspaceId()).orElseThrow(), account, WorkspaceRole.MEMBER);
        assertThat(recheck(stamp)).as("a rejoin does not revive it").isEqualTo(Recheck.STALE);
        assertThat(capture(actor, binding, dm).orElseThrow().consentEpoch()).isEqualTo(ScopeStamp.NO_GRANT);
    }

    /**
     * Grant case 15: an unlink refuses the asker before the grant is read, and revokes the grant in its transaction.
     * After a relink, the grant stays revoked, so a new question opens on the default list.
     */
    @Test
    void shouldRefuseAnUnlinkedAskerAndOpenTheDefaultListAfterARelink() {
        grantPersonalContext();
        ScopeStamp stamp = capture(actor, binding, dm).orElseThrow();

        accountService.unlinkIdentity(account, identity);

        assertThat(grantRevoked()).isTrue();
        assertThat(recheck(stamp)).isEqualTo(Recheck.STALE);
        link(account, subject, team);
        assertThat(recheck(stamp)).as("a relink does not revive it").isEqualTo(Recheck.STALE);
        assertThat(capture(actor, binding, dm).orElseThrow().consentEpoch()).isEqualTo(ScopeStamp.NO_GRANT);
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
        IdentityProvider slack = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() -> providers.save(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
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
