package de.tum.cit.aet.hephaestus.context.connections.connection.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectAttempt;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionCompletion;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Single-use proof for the OAuth state nonce against a REAL Postgres. {@link OAuthStateNonceStoreTest}
 * mocks the repository, so it can only assert the store maps row-count→boolean — it cannot prove the
 * {@code UPDATE ... WHERE consumed_at IS NULL} conditional actually claims a nonce at-most-once. That
 * atomic claim is the replay defence: with a captured state token inside the HMAC TTL, an attacker
 * still gets exactly one callback because the second consume loses the row race.
 *
 * <p>This drives the real {@link OAuthStateNonceStore} (real {@code @Transactional} + JPQL) and, in
 * the concurrent case, two simultaneous transactions contending for the same nonce row — Postgres
 * serializes the UPDATE on the row lock so exactly one sees {@code rowcount == 1}.
 */
class OAuthStateNonceStoreIntegrationTest extends BaseIntegrationTest {

    /** The provider's answer names no workspace until its state is checked. */
    @Autowired
    private OAuthStateNonceStore callback;

    private OAuthStateNonceStore store;

    /** Each call of this test binds the workspace that it names. */
    @Autowired
    void callers(FixtureSql fixtures, OAuthStateNonceStore store) {
        this.store = fixtures.asWorkspaceCaller(store);
    }

    private long fixtureWorkspaceId;
    private long accountId;

    @BeforeEach
    void ownWorkspace() {
        accountId =
                Objects.requireNonNull(accounts.save(new Account("Nonce admin")).getId());
        fixtureWorkspaceId = workspaces
                .save(WorkspaceTestFixtures.activeWorkspace(
                        "nonce-" + UUID.randomUUID().toString().substring(0, 8)))
                .getId();
    }

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionCompletion callbacks;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "SLACK"})
    void shouldLeaveNoConnectionWhenNobodyFinishesTheAttempt(IntegrationKind kind) {
        var first = attempt(kind);
        var second = attempt(kind);

        assertThat(connections.findByWorkspaceId(fixtureWorkspaceId)).isEmpty();
        assertThat(first.connectionId()).isNull();
        assertThat(attemptConnection(first)).isNull();
        assertThat(attemptConnection(second)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "SLACK"})
    void shouldRefuseTheOldAttemptWhenStartingAgainAfterUninstall(IntegrationKind kind) {
        long connected = activeConnection(kind);
        var original = attempt(kind);
        if (IntegrationKind.GITHUB.equals(kind))
            assertThat(original.connectionId()).isNull();
        else assertThat(original.connectionId()).isEqualTo(connected);
        reach(connected, ConnectionState.DISCONNECTED);

        var replacement = attempt(kind);

        assertThat(replacement.connectionId()).isNull();
        assertThatThrownBy(() -> attemptConnection(original)).isInstanceOf(IllegalStateException.class);
        assertThat(attemptConnection(replacement)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "SLACK"})
    void shouldRefuseTheOldAttemptEvenAfterTheSameConnectionIsBack(IntegrationKind kind) {
        long connected = activeConnection(kind);
        var original = attempt(kind);
        reach(connected, ConnectionState.DISCONNECTED);
        reach(connected, ConnectionState.ACTIVE);

        assertThatThrownBy(() -> attemptConnection(original)).isInstanceOf(IllegalStateException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "SLACK"})
    void shouldRefuseAFirstAttemptOnceAnotherConnectionHasEnded(IntegrationKind kind) {
        var first = attempt(kind);
        long connected = activeConnection(kind);
        // The person can have chosen the instance that is active now.
        assertThat(attemptConnection(first)).isNull();

        reach(connected, ConnectionState.DISCONNECTED);

        assertThatThrownBy(() -> attemptConnection(first)).isInstanceOf(IllegalStateException.class);
    }

    private ConnectAttempt attempt(IntegrationKind kind) {
        String nonce = UUID.randomUUID().toString().replace("-", "");
        Instant issued = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        store.issue(nonce, fixtureWorkspaceId, kind, issued, accountId);
        return WorkFixtures.inWorkspace(
                fixtureWorkspaceId,
                () -> callback.boundAttempt(nonce, new ConnectAttempt(fixtureWorkspaceId, kind, issued, accountId)));
    }

    private long activeConnection(IntegrationKind kind) {
        ConnectionConfig config = IntegrationKind.GITHUB.equals(kind)
                ? new GitHubAppConfig(null, null)
                : new SlackConfig("instance-" + fixtureWorkspaceId, null);
        var connection = config instanceof SlackConfig slack
                ? ConnectionFixtures.slack(fixtureWorkspaceId, slack)
                : new Connection(fixtureWorkspaceId, kind, config);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return Objects.requireNonNull(connections.saveAndFlush(connection).getId());
    }

    private @Nullable Connection attemptConnection(ConnectAttempt attempt) {
        return WorkFixtures.inWorkspace(
                        fixtureWorkspaceId, () -> Optional.ofNullable(callbacks.findAttemptConnection(attempt)))
                .orElse(null);
    }

    private void reach(long connectionId, ConnectionState state) {
        fixtureSql
                .transactionsOf(fixtureWorkspaceId)
                .executeWithoutResult(status -> ConnectionFixtures.reachState(
                        connections
                                .findByIdAndWorkspaceId(connectionId, fixtureWorkspaceId)
                                .orElseThrow(),
                        state));
    }

    @Test
    void shouldRefuseAStateWhenTheProviderHasNoOAuthCallback() {
        var workspace = workspaces.findById(fixtureWorkspaceId).orElseThrow();
        // Without the check, an existing connection is enough to start a request that no callback can finish.
        connections.save(new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.com", 42L, null)));
        String nonce = "kind-" + Long.toHexString(System.nanoTime());

        assertThatThrownBy(
                        () -> store.issue(nonce, fixtureWorkspaceId, IntegrationKind.GITLAB, Instant.now(), accountId))
                .hasStackTraceContaining("ck_oauth_state_nonce_kind");
    }

    @Test
    void aNonceCanBeConsumedExactlyOnce() {
        String nonce = "seq-" + Long.toHexString(System.nanoTime()); // <= 32 chars (column limit)
        var binding = new ConnectAttempt(
                fixtureWorkspaceId, IntegrationKind.GITHUB, Instant.now().truncatedTo(ChronoUnit.SECONDS), accountId);
        store.issue(nonce, fixtureWorkspaceId, IntegrationKind.GITHUB, binding.issuedAt(), accountId);

        assertThat(callback.tryConsume(nonce, binding)).as("first consume wins").isTrue();
        assertThat(callback.tryConsume(nonce, binding))
                .as("a replay of the same nonce is rejected")
                .isFalse();
    }

    @Test
    void mismatchedSignedContextDoesNotConsumeNonce() {
        String nonce = "bound-" + Long.toHexString(System.nanoTime());
        Instant issued = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        store.issue(nonce, fixtureWorkspaceId, IntegrationKind.GITHUB, issued, accountId);
        assertThat(callback.tryConsume(
                        nonce, new ConnectAttempt(fixtureWorkspaceId + 1, IntegrationKind.GITHUB, issued, accountId)))
                .isFalse();
        assertThat(callback.tryConsume(
                        nonce, new ConnectAttempt(fixtureWorkspaceId, IntegrationKind.SLACK, issued, accountId)))
                .isFalse();
        assertThat(callback.tryConsume(
                        nonce,
                        new ConnectAttempt(
                                fixtureWorkspaceId, IntegrationKind.GITHUB, issued.plusSeconds(1), accountId)))
                .isFalse();
        assertThat(callback.tryConsume(
                        nonce, new ConnectAttempt(fixtureWorkspaceId, IntegrationKind.GITHUB, issued, accountId + 1)))
                .isFalse();
        assertThat(callback.tryConsume(
                        nonce, new ConnectAttempt(fixtureWorkspaceId, IntegrationKind.GITHUB, issued, accountId)))
                .isTrue();
    }

    @Test
    void shouldNotUseUpTheStateWhenABlockOfTheAccountCommitsBesideTheCallback() throws Exception {
        String nonce = "blocked-" + Long.toHexString(System.nanoTime());
        var binding = new ConnectAttempt(
                fixtureWorkspaceId, IntegrationKind.GITHUB, Instant.now().truncatedTo(ChronoUnit.SECONDS), accountId);
        store.issue(nonce, fixtureWorkspaceId, IntegrationKind.GITHUB, binding.issuedAt(), accountId);

        var block = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> fixtureRows.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", accountId));
        var consumed = CompletableFuture.supplyAsync(
                OrganizationJobs.captureSupplier(() -> callback.tryConsume(nonce, binding)));
        block.commitAfter(consumed);

        assertThat(consumed.get(20, TimeUnit.SECONDS)).isFalse();
        assertThat(fixtureRows.queryForObject(
                        "SELECT consumed_at IS NULL FROM oauth_state_nonce WHERE nonce = ?", Boolean.class, nonce))
                .isTrue();
    }

    @Test
    void consumingAnUnknownNonceFailsClosed() {
        // No backing row (e.g. a forged state whose HMAC somehow validated) → reject, never accept.
        assertThat(callback.tryConsume(
                        "absent-" + Long.toHexString(System.nanoTime()),
                        new ConnectAttempt(fixtureWorkspaceId, IntegrationKind.GITHUB, Instant.now(), accountId)))
                .isFalse();
    }

    @Test
    void concurrentConsumesOfOneNonceProduceExactlyOneWinner() throws Exception {
        String nonce = "race-" + Long.toHexString(System.nanoTime()); // <= 32 chars (column limit)
        var binding = new ConnectAttempt(
                fixtureWorkspaceId, IntegrationKind.GITHUB, Instant.now().truncatedTo(ChronoUnit.SECONDS), accountId);
        store.issue(nonce, fixtureWorkspaceId, IntegrationKind.GITHUB, binding.issuedAt(), accountId);

        // Two OAuth callbacks land at once (a vendor retrying the redirect). The atomic conditional
        // UPDATE must let only ONE flip unconsumed→consumed; without the consumed_at IS NULL guard
        // both would "succeed" and an attacker's replay would be honoured.
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            Future<Boolean> first = pool.submit(consume(nonce, binding, ready, go));
            Future<Boolean> second = pool.submit(consume(nonce, binding, ready, go));
            ready.await(10, TimeUnit.SECONDS);
            go.countDown();

            boolean r1 = first.get(15, TimeUnit.SECONDS);
            boolean r2 = second.get(15, TimeUnit.SECONDS);
            assertThat(List.of(r1, r2))
                    .as("exactly one concurrent consume wins")
                    .containsExactlyInAnyOrder(true, false);
        } finally {
            pool.shutdownNow();
        }
    }

    private Callable<Boolean> consume(String nonce, ConnectAttempt binding, CountDownLatch ready, CountDownLatch go) {
        return OrganizationJobs.captureCall(() -> {
            ready.countDown();
            go.await(10, TimeUnit.SECONDS);
            return callback.tryConsume(nonce, binding);
        });
    }
}
