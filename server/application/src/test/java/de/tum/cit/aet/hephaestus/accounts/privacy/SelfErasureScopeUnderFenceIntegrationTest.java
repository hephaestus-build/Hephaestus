package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * An account self-erasure freezes the scope that it resolves under the write fence (#6187). A writer that commits the
 * person's first mirror row while the erasure waits for the fence is inside the frozen selection.
 */
class SelfErasureScopeUnderFenceIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private PersonDataService personData;

    @Autowired
    private PeopleRegistryService people;

    @Autowired
    private Removals removals;

    @Autowired
    private ProviderUserRepository users;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Test
    void shouldEraseAFirstMirrorRowThatAFencedWriterCommitsWhileTheErasureWaits() throws Exception {
        IdentityProvider provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        long nativeId = Unique.id();
        var identity = new PersonIdentity(Objects.requireNonNull(provider.getId()), Long.toString(nativeId), null);
        long account = people.ensureHuman(identity, "Fenced developer").requireAccountId();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_user WHERE server_id=? AND native_number=?",
                        Long.class,
                        provider.getId(),
                        nativeId))
                .isZero();

        Set<UUID> earlierRequests = Set.copyOf(requestIds());
        var writerPid = new CompletableFuture<Integer>();
        var commit = new CountDownLatch(1);
        long user;
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            // A fenced writer holds the person's key and writes their first mirror row in its own transaction. A real
            // mirror upsert takes no key; ScmRestrictedIdentitySweep covers that one.
            Future<Long> writing = executor.submit(OrganizationJobs.captureCall(() -> new TransactionTemplate(
                            transactionManager)
                    .execute(status -> {
                        long written;
                        try {
                            assertThat(removals.holdForWrite(List.of(identity))).isTrue();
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
                    })));
            int writer = writerPid.get(30, TimeUnit.SECONDS);
            Future<?> erasing = executor.submit(OrganizationJobs.capture(() -> personData.eraseForAccount(account)));
            try {
                // The erasure has resolved the person without the row and now waits for the writer's key.
                awaitBlockedBy(writer, erasing);
                assertThat(erasing).isNotDone();
            } finally {
                commit.countDown();
            }
            user = Objects.requireNonNull(writing.get(30, TimeUnit.SECONDS));
            erasing.get(60, TimeUnit.SECONDS);
        }

        assertThat(jdbc.queryForObject("SELECT login FROM provider_user WHERE id=?", String.class, user))
                .isEqualTo("erased:" + user);
        assertThat(jdbc.queryForObject(
                        "SELECT name IS NULL AND email IS NULL FROM provider_user WHERE id=?", Boolean.class, user))
                .isTrue();
        // The request erased the row itself, so its receipt counts it. A completed request keeps no scope, so it is
        // the one request that the erasure added.
        List<UUID> added = requestIds().stream()
                .filter(id -> !earlierRequests.contains(id))
                .toList();
        assertThat(added).hasSize(1);
        assertThat(jdbc.queryForObject(
                        "SELECT (completed_json::jsonb)->'provider_user'->>'count' FROM person_data_request WHERE id=?",
                        String.class,
                        added.getFirst()))
                .isEqualTo("1");
    }

    private List<UUID> requestIds() {
        return jdbc.query(
                "SELECT id FROM person_data_request", (rs, row) -> Objects.requireNonNull(rs.getObject(1, UUID.class)));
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
