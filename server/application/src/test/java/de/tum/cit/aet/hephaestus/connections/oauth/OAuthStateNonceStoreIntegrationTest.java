package de.tum.cit.aet.hephaestus.connections.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.scm.github.connect.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.slack.connect.SlackConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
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

    @Autowired
    private OAuthStateNonceStore store;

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
    private OAuthCallbackService callbacks;

    @Autowired
    private TransactionTemplate transactions;

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITHUB", "SLACK"})
    void shouldLeaveNoConnectionWhenNobodyFinishesTheAttempt(IntegrationKind kind) {
        var first = attempt(kind);
        var second = attempt(kind);

        assertThat(connections.findByWorkspaceId(fixtureWorkspaceId)).isEmpty();
        assertThat(first.connectionId()).isNull();
        assertThat(callbacks.findAttemptConnection(first)).isNull();
        assertThat(callbacks.findAttemptConnection(second)).isNull();
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITHUB", "SLACK"})
    void shouldRefuseTheOldAttemptWhenStartingAgainAfterUninstall(IntegrationKind kind) {
        long connected = activeConnection(kind);
        var original = attempt(kind);
        assertThat(original.connectionId()).isEqualTo(connected);
        reach(connected, IntegrationState.UNINSTALLED);

        var replacement = attempt(kind);

        assertThat(replacement.connectionId()).isNull();
        assertThatThrownBy(() -> callbacks.findAttemptConnection(original)).isInstanceOf(IllegalStateException.class);
        assertThat(callbacks.findAttemptConnection(replacement)).isNull();
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITHUB", "SLACK"})
    void shouldRefuseTheOldAttemptEvenAfterTheSameConnectionIsBack(IntegrationKind kind) {
        long connected = activeConnection(kind);
        var original = attempt(kind);
        reach(connected, IntegrationState.UNINSTALLED);
        reach(connected, IntegrationState.ACTIVE);

        assertThatThrownBy(() -> callbacks.findAttemptConnection(original)).isInstanceOf(IllegalStateException.class);
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITHUB", "SLACK"})
    void shouldRefuseAFirstAttemptOnceAnotherConnectionHasEnded(IntegrationKind kind) {
        var first = attempt(kind);
        long connected = activeConnection(kind);
        // The person can have chosen the instance that is active now.
        assertThat(callbacks.findAttemptConnection(first)).isNull();

        reach(connected, IntegrationState.UNINSTALLED);

        assertThatThrownBy(() -> callbacks.findAttemptConnection(first)).isInstanceOf(IllegalStateException.class);
    }

    private OAuthStateService.StateBinding attempt(IntegrationKind kind) {
        String nonce = UUID.randomUUID().toString().replace("-", "");
        Instant issued = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        store.issue(nonce, fixtureWorkspaceId, kind, issued, accountId);
        return store.boundAttempt(
                nonce, new OAuthStateService.StateBinding(fixtureWorkspaceId, kind, issued, accountId));
    }

    private long activeConnection(IntegrationKind kind) {
        String instanceKey = "instance-" + fixtureWorkspaceId;
        ConnectionConfig config = kind == IntegrationKind.GITHUB
                ? new GitHubAppConfig(null, null, null)
                : new SlackConfig(instanceKey, null, null);
        var connection = new Connection(fixtureWorkspaceId, kind, instanceKey, config);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        return Objects.requireNonNull(connections.saveAndFlush(connection).getId());
    }

    private void reach(long connectionId, IntegrationState state) {
        transactions.executeWithoutResult(status -> ConnectionFixtures.reachState(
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
                workspace.getId(),
                IntegrationKind.GITLAB,
                "https://gitlab.com",
                new GitLabConfig("https://gitlab.com", 42L, null)));
        String nonce = "kind-" + Long.toHexString(System.nanoTime());

        assertThatThrownBy(
                        () -> store.issue(nonce, fixtureWorkspaceId, IntegrationKind.GITLAB, Instant.now(), accountId))
                .hasStackTraceContaining("ck_oauth_state_nonce_kind");
    }

    @Test
    void aNonceCanBeConsumedExactlyOnce() {
        String nonce = "seq-" + Long.toHexString(System.nanoTime()); // <= 32 chars (column limit)
        var binding = new OAuthStateService.StateBinding(
                fixtureWorkspaceId, IntegrationKind.GITHUB, Instant.now().truncatedTo(ChronoUnit.SECONDS), accountId);
        store.issue(nonce, fixtureWorkspaceId, IntegrationKind.GITHUB, binding.issuedAt(), accountId);

        assertThat(store.tryConsume(nonce, binding)).as("first consume wins").isTrue();
        assertThat(store.tryConsume(nonce, binding))
                .as("a replay of the same nonce is rejected")
                .isFalse();
    }

    @Test
    void mismatchedSignedContextDoesNotConsumeNonce() {
        String nonce = "bound-" + Long.toHexString(System.nanoTime());
        Instant issued = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        store.issue(nonce, fixtureWorkspaceId, IntegrationKind.GITHUB, issued, accountId);
        assertThat(store.tryConsume(
                        nonce,
                        new OAuthStateService.StateBinding(
                                fixtureWorkspaceId + 1, IntegrationKind.GITHUB, issued, accountId)))
                .isFalse();
        assertThat(store.tryConsume(
                        nonce,
                        new OAuthStateService.StateBinding(
                                fixtureWorkspaceId, IntegrationKind.SLACK, issued, accountId)))
                .isFalse();
        assertThat(store.tryConsume(
                        nonce,
                        new OAuthStateService.StateBinding(
                                fixtureWorkspaceId, IntegrationKind.GITHUB, issued.plusSeconds(1), accountId)))
                .isFalse();
        assertThat(store.tryConsume(
                        nonce,
                        new OAuthStateService.StateBinding(
                                fixtureWorkspaceId, IntegrationKind.GITHUB, issued, accountId + 1)))
                .isFalse();
        assertThat(store.tryConsume(
                        nonce,
                        new OAuthStateService.StateBinding(
                                fixtureWorkspaceId, IntegrationKind.GITHUB, issued, accountId)))
                .isTrue();
    }

    @Test
    void consumingAnUnknownNonceFailsClosed() {
        // No backing row (e.g. a forged state whose HMAC somehow validated) → reject, never accept.
        assertThat(store.tryConsume(
                        "absent-" + Long.toHexString(System.nanoTime()),
                        new OAuthStateService.StateBinding(
                                fixtureWorkspaceId, IntegrationKind.GITHUB, Instant.now(), accountId)))
                .isFalse();
    }

    @Test
    void concurrentConsumesOfOneNonceProduceExactlyOneWinner() throws Exception {
        String nonce = "race-" + Long.toHexString(System.nanoTime()); // <= 32 chars (column limit)
        var binding = new OAuthStateService.StateBinding(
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

    private Callable<Boolean> consume(
            String nonce, OAuthStateService.StateBinding binding, CountDownLatch ready, CountDownLatch go) {
        return () -> {
            ready.countDown();
            go.await(10, TimeUnit.SECONDS);
            return store.tryConsume(nonce, binding);
        };
    }
}
