package de.tum.cit.aet.hephaestus.accounts.auth.clientsession;

import static de.tum.cit.aet.hephaestus.accounts.auth.clientsession.ClientSignInFlow.CALLBACK;
import static de.tum.cit.aet.hephaestus.accounts.auth.clientsession.ClientSignInFlow.CLIENT_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountService;
import de.tum.cit.aet.hephaestus.accounts.auth.AuthSessionService;
import de.tum.cit.aet.hephaestus.accounts.auth.SessionRevocation;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountFeature;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountFeatureRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestErasure;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Proves the one lock order — account, then client session, then issued tokens — against real PostgreSQL
 * transactions. Each case runs the first operation to completion inside a transaction that stays open,
 * starts the second on another thread, waits until PostgreSQL reports it blocked on a row lock, then
 * commits the first. Every pair is run in both acquisition orders; both must finish without a deadlock
 * abort, and once a revocation has committed no token of the family authenticates or refreshes.
 */
class ClientSessionConcurrencyIntegrationTest extends RealAuthIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ClientSessionService clientSessions;

    @Autowired
    private SessionRevocation sessionRevocation;

    @Autowired
    private AuthSessionService authSessions;

    @Autowired
    private AccountService accountService;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private AccountFeatureRepository accountFeatureRepository;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private HephaestusJwtIssuer jwtIssuer;

    @Autowired
    private ClientSessionRepository sessionRepository;

    @Autowired
    private ClientSessionPruner pruner;

    @Autowired
    private InstalledClientRegistry registry;

    @Autowired
    private JwtDecoder jwtDecoder;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    /** Ends each user name of a test, so that no other test signs the same person in. */
    private final String suffix = Unique.name("");

    private ClientSignInFlow flow;
    private TransactionTemplate tx;

    @BeforeEach
    void setUpFlow() {
        flow = new ClientSignInFlow(webTestClient);
        tx = new TransactionTemplate(transactionManager);
    }

    @Test
    void shouldEndTheRotatedFamilyWhenASignOutByItsSessionIdWaitsBehindARefresh() throws Exception {
        ClientSignInFlow.Tokens r0 = flow.signIn("race-single-a" + suffix);
        UUID sid = ClientSignInFlow.sid(r0.accessToken());
        Long accountId = accountOf(r0);

        Outcome<Optional<ClientSessionService.ClientTokens>, Boolean> outcome =
                inOrder(() -> clientSessions.refresh(r0.refreshToken(), null, null), () -> {
                    authSessions.revokeSession(accountId, sid);
                    return true;
                });

        ClientSessionService.ClientTokens rotated = outcome.first().orElseThrow();
        assertFamilyDead(rotated.accessToken(), rotated.refreshToken());
    }

    @Test
    void shouldRefuseTheRefreshWhenItWaitsBehindASingleSessionRevoke() throws Exception {
        ClientSignInFlow.Tokens r0 = flow.signIn("race-single-b" + suffix);
        UUID sid = ClientSignInFlow.sid(r0.accessToken());
        Long accountId = accountOf(r0);

        Outcome<Boolean, Optional<ClientSessionService.ClientTokens>> outcome = inOrder(
                () -> {
                    authSessions.revokeSession(accountId, sid);
                    return true;
                },
                () -> clientSessions.refresh(r0.refreshToken(), null, null));

        assertThat(outcome.second()).isEmpty();
        assertFamilyDead(r0.accessToken(), r0.refreshToken());
    }

    @Test
    void shouldMintOnceAndThenEndTheFamilyWhenTheSameSecretIsRefreshedTwiceConcurrently() throws Exception {
        ClientSignInFlow.Tokens r0 = flow.signIn("race-same-secret" + suffix);
        UUID sid = sidOf(r0.accessToken());

        Outcome<Optional<ClientSessionService.ClientTokens>, Optional<ClientSessionService.ClientTokens>> outcome =
                inOrder(
                        () -> clientSessions.refresh(r0.refreshToken(), null, null),
                        () -> clientSessions.refresh(r0.refreshToken(), null, null));

        ClientSessionService.ClientTokens minted = outcome.first().orElseThrow();
        assertThat(outcome.second()).isEmpty();
        assertThat(sessionRepository.findById(sid).orElseThrow().getRevokedReason())
                .isEqualTo(IssuedJwt.RevokedReason.REFRESH_REUSE);
        assertFamilyDead(minted.accessToken(), minted.refreshToken());
        flow.assertRejected(r0.accessToken());
    }

    @Test
    void shouldEraseTheTokenARefreshMintedWhenAPurgeWaitsBehindIt() throws Exception {
        ClientSignInFlow.Tokens tokens = flow.signIn("race-purge-a" + suffix);
        Long accountId = accountOf(tokens);
        UUID sid = sidOf(tokens.accessToken());
        flow.handoff("race-purge-a" + suffix);
        var erasure = accountStores().firstLook(Duration.ZERO).build();

        Outcome<Optional<ClientSessionService.ClientTokens>, Boolean> outcome =
                inOrder(() -> clientSessions.refresh(tokens.refreshToken(), null, null), () -> {
                    erasure.eraseForAccount(accountId);
                    return true;
                });

        ErasureFixtures.goOnPastOpenWrites(erasure, accountId);

        ClientSessionService.ClientTokens minted = outcome.first().orElseThrow();
        flow.assertRejected(minted.accessToken());
        flow.assertRefreshRefused(minted.refreshToken());
        assertErased(accountId, sid);
    }

    /**
     * The purge is held after it has taken the account row (a row lock on one of the account's feature
     * rows stalls its first delete), so the refresh is proven to wait on the purge's account lock. The erasure is
     * already past its wait for open writes, because the transaction that holds the feature row would hold that wait.
     */
    @Test
    void shouldRefuseTheRefreshWhenItWaitsBehindAPurgeThatHoldsTheAccount() throws Exception {
        var erasure = accountStores().build();
        ClientSignInFlow.Tokens tokens = flow.signIn("race-purge-b" + suffix);
        Long accountId = accountOf(tokens);
        UUID sid = sidOf(tokens.accessToken());
        accountFeatureRepository.save(new AccountFeature(accountId, "conversation_access"));
        var request = Objects.requireNonNull(tx.execute(status -> erasure.admitAccountErasure(accountId)));
        ErasureFixtures.pastTheOpenWrites(jdbc, request.getId());

        CountDownLatch featureHeld = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        var holder = new AtomicLong();
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            Future<Boolean> blocker = pool.submit(() -> tx.execute(status -> {
                holder.set(ownBackend());
                jdbc.queryForList("SELECT flag FROM account_feature WHERE account_id = ? FOR UPDATE", accountId);
                featureHeld.countDown();
                await(release);
                return true;
            }));
            assertThat(featureHeld.await(20, TimeUnit.SECONDS)).isTrue();
            Future<Boolean> purge = pool.submit(() -> {
                erasure.eraseForAccount(accountId);
                return true;
            });
            long purging = awaitWaiterBehind(holder.get(), purge);
            Future<Optional<ClientSessionService.ClientTokens>> refresh =
                    pool.submit(() -> clientSessions.refresh(tokens.refreshToken(), null, null));
            awaitWaiterBehind(purging, refresh);
            release.countDown();

            assertThat(blocker.get(20, TimeUnit.SECONDS)).isTrue();
            assertThat(purge.get(20, TimeUnit.SECONDS)).isTrue();
            assertThat(refresh.get(20, TimeUnit.SECONDS)).isEmpty();
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
        flow.assertRejected(tokens.accessToken());
        flow.assertRefreshRefused(tokens.refreshToken());
        assertErased(accountId, sid);
    }

    /**
     * A purge ends its pass while a transaction that was writing at its start is open, and erases nothing yet (#6793).
     * The rows of the account's sessions stay until a later pass, but no session works after this one.
     */
    @Test
    void shouldRefuseTheRefreshWhileAPurgeWaitsForAnOpenWrite() throws Exception {
        var erasure = accountStores().firstLook(Duration.ZERO).build();
        ClientSignInFlow.Tokens tokens = flow.signIn("race-purge-c" + suffix);
        Long accountId = accountOf(tokens);
        UUID sid = sidOf(tokens.accessToken());
        accountFeatureRepository.save(new AccountFeature(accountId, "conversation_access"));

        CountDownLatch featureHeld = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Boolean> writer = pool.submit(() -> tx.execute(status -> {
                jdbc.queryForList("SELECT flag FROM account_feature WHERE account_id = ? FOR UPDATE", accountId);
                featureHeld.countDown();
                await(release);
                return true;
            }));
            assertThat(featureHeld.await(20, TimeUnit.SECONDS)).isTrue();

            erasure.eraseForAccount(accountId);

            assertThat(jdbc.queryForObject(
                            "SELECT waiting_for FROM person_data_request WHERE (scope_json::jsonb)->>'accountId' = ?",
                            String.class,
                            accountId.toString()))
                    .isEqualTo("OPEN_WRITES");
            assertThat(sessionRepository.findById(sid)).isPresent();
            flow.assertRejected(tokens.accessToken());
            flow.assertRefreshRefused(tokens.refreshToken());
            release.countDown();
            assertThat(writer.get(20, TimeUnit.SECONDS)).isTrue();
        } finally {
            release.countDown();
            pool.shutdownNow();
        }

        ErasureFixtures.goOnPastOpenWrites(erasure, accountId);
        assertErased(accountId, sid);
    }

    /** An account's purge visits every store. These are the ones that hold a session or its account. */
    private TestErasure accountStores() {
        return TestErasure.of(beans)
                .only(
                        "account_feature",
                        "issued_jwt",
                        "client_session",
                        "client_sign_in_handoff",
                        "identity",
                        "account");
    }

    private void assertErased(Long accountId, UUID sid) {
        assertThat(sessionRepository.findById(sid)).isEmpty();
        for (String table : List.of("client_session", "client_sign_in_handoff", "issued_jwt")) {
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM " + table + " WHERE account_id = ?", Long.class, accountId))
                    .as(table)
                    .isZero();
        }
    }

    @Test
    void shouldRevokeTheTokenARefreshMintedWhenSignOutEverywhereWaitsBehindIt() throws Exception {
        ClientSignInFlow.Tokens target = flow.signIn("race-all-a" + suffix);
        ClientSignInFlow.Tokens keeper = flow.signIn("race-all-a" + suffix);
        Long accountId = accountOf(target);

        Outcome<Optional<ClientSessionService.ClientTokens>, Boolean> outcome =
                inOrder(() -> clientSessions.refresh(target.refreshToken(), null, null), () -> {
                    authSessions.revokeAllExcept(accountId, jtiOf(keeper.accessToken()), sidOf(keeper.accessToken()));
                    return true;
                });

        ClientSessionService.ClientTokens rotated = outcome.first().orElseThrow();
        assertFamilyDead(rotated.accessToken(), rotated.refreshToken());
        flow.assertAccepted(keeper.accessToken());
        flow.rotate(keeper.refreshToken());
    }

    @Test
    void shouldRefuseTheRefreshWhenItWaitsBehindSignOutEverywhere() throws Exception {
        ClientSignInFlow.Tokens target = flow.signIn("race-all-b" + suffix);
        Long accountId = accountOf(target);

        Outcome<Integer, Optional<ClientSessionService.ClientTokens>> outcome = inOrder(
                () -> sessionRevocation.revokeAccount(
                        accountId, IssuedJwt.RevokedReason.SIGN_OUT_EVERYWHERE, null, null),
                () -> clientSessions.refresh(target.refreshToken(), null, null));

        assertThat(outcome.second()).isEmpty();
        assertFamilyDead(target.accessToken(), target.refreshToken());
    }

    @Test
    void shouldRevokeTheTokenARefreshMintedWhenAnAdministratorsRevokeAllWaitsBehindIt() throws Exception {
        ClientSignInFlow.Tokens target = flow.signIn("race-admin-a" + suffix);
        Long accountId = accountOf(target);

        Outcome<Optional<ClientSessionService.ClientTokens>, Integer> outcome = inOrder(
                () -> clientSessions.refresh(target.refreshToken(), null, null),
                () -> accountService.adminRevokeAllSessions(accountId, accountId));

        ClientSessionService.ClientTokens rotated = outcome.first().orElseThrow();
        assertThat(outcome.second()).isPositive();
        assertFamilyDead(rotated.accessToken(), rotated.refreshToken());
    }

    @Test
    void shouldRevokeTheTokenARefreshMintedWhenAccountDeletionWaitsBehindIt() throws Exception {
        ClientSignInFlow.Tokens target = flow.signIn("race-delete-a" + suffix);
        Long accountId = accountOf(target);

        Outcome<Optional<ClientSessionService.ClientTokens>, Boolean> outcome =
                inOrder(() -> clientSessions.refresh(target.refreshToken(), null, null), () -> {
                    TestErasure.accountsWhoseDeletionStartsNoErasure(beans).softDelete(accountId);
                    return true;
                });

        ClientSessionService.ClientTokens rotated = outcome.first().orElseThrow();
        assertFamilyDead(rotated.accessToken(), rotated.refreshToken());
    }

    @Test
    void shouldRefuseTheRefreshWhenItWaitsBehindAccountDeletion() throws Exception {
        ClientSignInFlow.Tokens target = flow.signIn("race-delete-b" + suffix);
        Long accountId = accountOf(target);

        Outcome<Boolean, Optional<ClientSessionService.ClientTokens>> outcome = inOrder(
                () -> {
                    TestErasure.accountsWhoseDeletionStartsNoErasure(beans).softDelete(accountId);
                    return true;
                },
                () -> clientSessions.refresh(target.refreshToken(), null, null));

        assertThat(outcome.second()).isEmpty();
        assertFamilyDead(target.accessToken(), target.refreshToken());
    }

    @Test
    void shouldEndTheNewSessionWhenRevokeAllWaitsBehindAnExchange() throws Exception {
        ClientSignInFlow.Handoff handoff = flow.handoff("race-exchange-a" + suffix);
        Long accountId = accountIdOf("race-exchange-a" + suffix);

        Outcome<Optional<ClientSessionService.ClientTokens>, Integer> outcome = inOrder(
                () -> clientSessions.exchange(CLIENT_ID, CALLBACK, handoff.code(), handoff.verifier(), null),
                () -> sessionRevocation.revokeAccount(accountId, IssuedJwt.RevokedReason.ADMIN_REVOKE, null, null));

        ClientSessionService.ClientTokens tokens = outcome.first().orElseThrow();
        assertFamilyDead(tokens.accessToken(), tokens.refreshToken());
    }

    @Test
    void shouldRefuseTheExchangeWhenItWaitsBehindRevokeAll() throws Exception {
        ClientSignInFlow.Handoff handoff = flow.handoff("race-exchange-b" + suffix);
        Long accountId = accountIdOf("race-exchange-b" + suffix);

        Outcome<Integer, Optional<ClientSessionService.ClientTokens>> outcome = inOrder(
                () -> sessionRevocation.revokeAccount(accountId, IssuedJwt.RevokedReason.ADMIN_REVOKE, null, null),
                () -> clientSessions.exchange(CLIENT_ID, CALLBACK, handoff.code(), handoff.verifier(), null));

        assertThat(outcome.second()).isEmpty();
        assertThat(sessionRepository.findLiveByAccountId(accountId, Instant.now()))
                .isEmpty();
    }

    @Test
    void shouldBurnAHandoffWhenRevokeAllWaitsBehindItsCreation() throws Exception {
        flow.handoff("race-create-a" + suffix);
        Long accountId = accountIdOf("race-create-a" + suffix);
        String verifier = Pkce.newSecret();

        Outcome<Optional<String>, Integer> outcome = inOrder(
                () -> createHandoff(accountId, verifier),
                () -> sessionRevocation.revokeAccount(accountId, IssuedJwt.RevokedReason.ADMIN_REVOKE, null, null));

        String code = outcome.first().orElseThrow();
        flow.exchange(CLIENT_ID, CALLBACK, code, verifier)
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    /**
     * A handoff whose creation had to wait for the revocation is a sign-in that completed after it:
     * account-wide revocation ends existing sessions, it does not bar the account from signing in again.
     */
    @Test
    void shouldCreateTheHandoffAfterwardsWhenItsCreationWaitsBehindRevokeAll() throws Exception {
        ClientSignInFlow.Tokens earlier = flow.signIn("race-create-b" + suffix);
        Long accountId = accountOf(earlier);
        String verifier = Pkce.newSecret();

        Outcome<Integer, Optional<String>> outcome = inOrder(
                () -> sessionRevocation.revokeAccount(accountId, IssuedJwt.RevokedReason.ADMIN_REVOKE, null, null),
                () -> createHandoff(accountId, verifier));

        assertFamilyDead(earlier.accessToken(), earlier.refreshToken());
        String code = outcome.second().orElseThrow();
        flow.exchange(CLIENT_ID, CALLBACK, code, verifier).expectStatus().isOk().expectBody(Void.class);
    }

    @Test
    void shouldMintTheDemotedRoleWhenAnIssuanceWaitsBehindADemotion() throws Exception {
        Long target = admin("race-demote-a-target" + suffix);
        Long actor = admin("race-demote-a-actor" + suffix);

        Outcome<Account, HephaestusJwtIssuer.Token> outcome = inOrder(
                () -> accountService.adminSetRole(target, "USER", actor),
                () -> jwtIssuer.issue(
                        target,
                        TokenConstraints.session(Instant.now().plus(Duration.ofHours(1)), Instant.now()),
                        null));

        Jwt minted = jwtDecoder.decode(outcome.second().value());
        assertThat(minted.getClaimAsStringList("roles")).doesNotContain("app_admin");
    }

    @Test
    void shouldRevokeTheAdminTokenWhenADemotionWaitsBehindItsIssuance() throws Exception {
        Long target = admin("race-demote-b-target" + suffix);
        Long actor = admin("race-demote-b-actor" + suffix);

        Outcome<HephaestusJwtIssuer.Token, Account> outcome = inOrder(
                () -> jwtIssuer.issue(
                        target, TokenConstraints.session(Instant.now().plus(Duration.ofHours(1)), Instant.now()), null),
                () -> accountService.adminSetRole(target, "USER", actor));

        assertThat(outcome.second().getAppRole()).isEqualTo(Account.AppRole.USER);
        flow.assertRejected(outcome.first().value());
    }

    @Test
    void shouldRevokeTheRotatedCookieTokenWhenRevokeAllWaitsBehindACookieRefresh() throws Exception {
        String cookie = webLogin("race-cookie-a" + suffix);
        Jwt token = jwtDecoder.decode(cookie);
        Long accountId = Long.parseLong(Objects.requireNonNull(token.getSubject()));
        MockHttpServletResponse response = new MockHttpServletResponse();

        Outcome<Boolean, Integer> outcome = inOrder(
                () -> authSessions.refresh(
                        accountId, jtiOf(cookie), constraintsOf(token), new MockHttpServletRequest(), response),
                () -> sessionRevocation.revokeAccount(
                        accountId, IssuedJwt.RevokedReason.SIGN_OUT_EVERYWHERE, null, null));

        assertThat(outcome.first()).isTrue();
        String rotated = Objects.requireNonNull(response.getCookie(cookieName)).getValue();
        flow.assertRejected(rotated);
        flow.assertRejected(cookie);
    }

    @Test
    void shouldMintNothingWhenACookieRefreshWaitsBehindRevokeAll() throws Exception {
        String cookie = webLogin("race-cookie-b" + suffix);
        Jwt token = jwtDecoder.decode(cookie);
        Long accountId = Long.parseLong(Objects.requireNonNull(token.getSubject()));
        MockHttpServletResponse response = new MockHttpServletResponse();

        inOrder(
                () -> sessionRevocation.revokeAccount(
                        accountId, IssuedJwt.RevokedReason.SIGN_OUT_EVERYWHERE, null, null),
                () -> authSessions.refresh(
                        accountId, jtiOf(cookie), constraintsOf(token), new MockHttpServletRequest(), response));

        assertThat(response.getCookie(cookieName)).isNull();
        flow.assertRejected(cookie);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM issued_jwt WHERE account_id = ? AND revoked_at IS NULL",
                        Long.class,
                        accountId))
                .isZero();
    }

    @Test
    @ResourceLock("the cleanup of client sessions")
    void shouldSkipTheLockedSessionWhenCleanupRunsWhileAnExpiredRefreshHoldsIt() throws Exception {
        ClientSignInFlow.Tokens tokens = flow.signIn("race-cleanup-a" + suffix);
        UUID sid = sidOf(tokens.accessToken());
        expire(sid);

        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Optional<ClientSessionService.ClientTokens>> refresh = pool.submit(() -> tx.execute(status -> {
                try {
                    return clientSessions.refresh(tokens.refreshToken(), null, null);
                } finally {
                    held.countDown();
                    await(release);
                }
            }));
            assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();

            pruner.prune();

            assertThat(sessionRepository.findById(sid)).isPresent();
            release.countDown();
            assertThat(refresh.get(20, TimeUnit.SECONDS)).isEmpty();
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
        pruner.prune();
        assertThat(sessionRepository.findById(sid)).isEmpty();
        flow.assertRejected(tokens.accessToken());
    }

    @Test
    @ResourceLock("the cleanup of client sessions")
    void shouldRefuseTheRefreshWhenItWaitsBehindCleanupDeletingItsExpiredSession() throws Exception {
        ClientSignInFlow.Tokens tokens = flow.signIn("race-cleanup-b" + suffix);
        UUID sid = sidOf(tokens.accessToken());
        expire(sid);

        Outcome<Boolean, Optional<ClientSessionService.ClientTokens>> outcome = inOrder(
                () -> {
                    pruner.prune();
                    return true;
                },
                () -> clientSessions.refresh(tokens.refreshToken(), null, null));

        assertThat(outcome.second()).isEmpty();
        assertThat(sessionRepository.findById(sid)).isEmpty();
        flow.assertRejected(tokens.accessToken());
    }

    record Outcome<A, B>(A first, B second) {}

    /**
     * Runs {@code first} to completion in a transaction held open, starts {@code second} on another
     * thread, waits until PostgreSQL reports a backend blocked by the first, then commits {@code first}.
     */
    private <A, B> Outcome<A, B> inOrder(Supplier<A> first, Supplier<B> second) throws Exception {
        CountDownLatch firstDone = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        var holder = new AtomicLong();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<A> a = pool.submit(() -> tx.execute(status -> {
                holder.set(ownBackend());
                try {
                    return first.get();
                } finally {
                    firstDone.countDown();
                    await(release);
                }
            }));
            assertThat(firstDone.await(20, TimeUnit.SECONDS))
                    .as("first operation completed")
                    .isTrue();
            if (a.isDone()) {
                a.get(); // surfaces the first operation's failure
            }
            Future<B> b = pool.submit(() -> tx.execute(status -> second.get()));
            awaitWaiterBehind(holder.get(), b);
            release.countDown();
            A firstResult = Objects.requireNonNull(a.get(20, TimeUnit.SECONDS));
            B secondResult = Objects.requireNonNull(b.get(20, TimeUnit.SECONDS));
            return new Outcome<>(firstResult, secondResult);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    /** The database backend of the transaction that calls this. */
    private long ownBackend() {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Long.class));
    }

    /**
     * Waits until PostgreSQL reports a backend that a lock of {@code holder} blocks, and returns it; {@code watched} must
     * not finish first. The backends of other tests wait for locks too, but not for one of this holder.
     */
    private long awaitWaiterBehind(long holder, Future<?> watched) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            if (watched.isDone()) {
                watched.get();
                fail("the operation finished without waiting for the locks held before it");
            }
            var waiting = jdbc.queryForList(
                    "SELECT pid FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND datname = current_database()"
                            + " AND ? = ANY(pg_blocking_pids(pid))",
                    Long.class,
                    holder);
            if (!waiting.isEmpty()) {
                return Objects.requireNonNull(waiting.getFirst());
            }
            Thread.sleep(20); // NOPMD - poll interval of a bounded wait
        }
        return fail("the second operation never blocked on a lock");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("release latch timed out");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** After a revocation commits: the access token no longer authenticates and the secret no longer refreshes. */
    private void assertFamilyDead(String accessToken, String refreshToken) {
        flow.assertRejected(accessToken);
        flow.assertRefreshRefused(refreshToken);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM issued_jwt WHERE session_id = ? AND revoked_at IS NULL",
                        Long.class,
                        sidOf(accessToken)))
                .isZero();
    }

    private Optional<String> createHandoff(Long accountId, String verifier) {
        Instant now = Instant.now();
        InstalledClient client = registry.find(CLIENT_ID, CALLBACK).orElseThrow();
        return clientSessions.createHandoff(
                accountId, client, ClientSignInFlow.challengeOf(verifier), now.plus(Duration.ofDays(7)), now);
    }

    private void expire(UUID sid) {
        jdbc.update(
                "UPDATE client_session SET session_expires_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(60)),
                sid);
    }

    private Long admin(String username) {
        webTestClient
                .post()
                .uri("/auth/dev-login")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("username", username, "admin", true))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        return accountIdOf(username);
    }

    private String webLogin(String username) {
        ResponseCookie cookie = webTestClient
                .post()
                .uri("/auth/dev-login")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("username", username, "admin", false))
                .exchange()
                .expectStatus()
                .isNoContent()
                .returnResult(Void.class)
                .getResponseCookies()
                .getFirst(cookieName);
        return Objects.requireNonNull(cookie).getValue();
    }

    private static TokenConstraints constraintsOf(Jwt token) {
        Object sessionExp = token.getClaim("session_exp");
        Object authTime = token.getClaim("auth_time");
        return TokenConstraints.session(
                Instant.ofEpochSecond(((Number) Objects.requireNonNull(sessionExp)).longValue()),
                Instant.ofEpochSecond(((Number) Objects.requireNonNull(authTime)).longValue()));
    }

    private Long accountIdOf(String username) {
        return Objects.requireNonNull(accountRepository
                .findByPrimaryEmail(username + "@dev.invalid")
                .orElseThrow()
                .getId());
    }

    private Long accountOf(ClientSignInFlow.Tokens tokens) {
        return ClientSignInFlow.accountId(tokens.accessToken());
    }

    private UUID sidOf(String accessToken) {
        return ClientSignInFlow.sid(accessToken);
    }

    private UUID jtiOf(String accessToken) {
        return ClientSignInFlow.jti(accessToken);
    }
}
