package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * An account self-erasure freezes the scope that it resolves under the write fence (#6187). A writer that commits the
 * person's first mirror row while the erasure waits for the fence is inside the frozen selection.
 */
class SelfErasureScopeUnderFenceIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ApplicationContext beans;

    @Autowired
    private PeopleRegistryService people;

    @Autowired
    private PersonDataWriteFence writeFence;

    @Autowired
    private UserRepository users;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void shouldEraseAFirstMirrorRowThatAFencedWriterCommitsWhileTheErasureWaits() throws Exception {
        IdentityProvider provider =
                IdentityProviderFixtures.provider(providers, IdentityProviderType.GITHUB, "https://github.com");
        long nativeId = Unique.id();
        var identity = new PersonIdentity(Objects.requireNonNull(provider.getId()), Long.toString(nativeId), null);
        long account = people.ensureHuman(identity, "Fenced developer").requireAccountId();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM \"user\" WHERE provider_id=? AND native_id=?",
                        Long.class,
                        provider.getId(),
                        nativeId))
                .isZero();

        var personData =
                TestErasure.of(beans).only("user", "identity", "account").build();
        var transactions = new TransactionTemplate(transactionManager);
        var writerPid = new CompletableFuture<Integer>();
        var commit = new CountDownLatch(1);
        long user;
        UUID request;
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            // A fenced writer holds the person's key and writes their first mirror row in its own transaction. A real
            // mirror upsert takes no key; ScmRestrictedIdentitySweep covers that one.
            Future<Long> writing = executor.submit(() -> transactions.execute(status -> {
                long written;
                try {
                    assertThat(writeFence.holdForWrite(List.of(identity))).isTrue();
                    written = Objects.requireNonNull(
                            users.saveAndFlush(TestUserFactory.createUser(nativeId, "fence-target", provider))
                                    .getId());
                } catch (RuntimeException | AssertionError failure) {
                    writerPid.completeExceptionally(failure);
                    throw failure;
                }
                writerPid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                try {
                    assertThat(commit.await(30, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
                return written;
            }));
            int writer = writerPid.get(30, TimeUnit.SECONDS);
            Future<UUID> admitting = executor.submit(
                    () -> transactions.execute(status -> Objects.requireNonNull(personData.admitAccountErasure(account))
                            .getId()));
            try {
                // The erasure has resolved the person without the row and now waits for the writer's key.
                awaitBlockedBy(writer, admitting);
                assertThat(admitting).isNotDone();
            } finally {
                commit.countDown();
            }
            user = Objects.requireNonNull(writing.get(30, TimeUnit.SECONDS));
            request = Objects.requireNonNull(admitting.get(60, TimeUnit.SECONDS));
        }

        ErasureFixtures.eraseAccount(personData, account);

        assertThat(jdbc.queryForObject("SELECT login FROM \"user\" WHERE id=?", String.class, user))
                .isEqualTo("erased:" + user);
        assertThat(jdbc.queryForObject(
                        "SELECT name IS NULL AND email IS NULL FROM \"user\" WHERE id=?", Boolean.class, user))
                .isTrue();
        // The request erased the row itself, so its receipt counts it.
        assertThat(jdbc.queryForObject(
                        "SELECT (completed_json::jsonb)->'user'->>'count' FROM person_data_request WHERE id=?",
                        String.class,
                        request))
                .isEqualTo("1");
    }

    /**
     * Until a session waits for an advisory lock that the backend {@code pid} holds, or {@code waiting} ends without
     * waiting. The writer holds only its native identity key, so that wait is the erasure's fence.
     */
    private void awaitBlockedBy(int pid, Future<?> waiting) {
        Awaitility.await().atMost(20, TimeUnit.SECONDS).until(() -> {
            jdbc.execute("SELECT pg_stat_clear_snapshot()");
            return waiting.isDone()
                    || Boolean.TRUE.equals(jdbc.queryForObject(
                            "SELECT EXISTS (SELECT FROM pg_locks l WHERE NOT l.granted AND l.locktype='advisory'"
                                    + " AND ? = ANY(pg_blocking_pids(l.pid)))",
                            Boolean.class,
                            pid));
        });
    }
}
