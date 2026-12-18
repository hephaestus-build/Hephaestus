package de.tum.cit.aet.hephaestus.integration.scm.github.installation.adoption;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * An adoption admits the installation's account and then provisions its workspace, which takes the copy fence. An
 * erasure of the same person takes the copy fence and then the account's identity lock. The adoption must take them in
 * the same order, or the two deadlock (#6190). An organization's adoption locks its workspace before provisioning takes
 * the copy fence, so its admission takes the copy fence too.
 */
class GitHubInstallationAdmissionLockOrderIntegrationTest extends BaseIntegrationTest {

    private static final long ACCOUNT_ID = 61_900L;

    @Autowired
    private GitHubInstallationRequests requests;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private PersonDataWriteFence fence;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private final ExecutorService threads = Executors.newFixedThreadPool(2);

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
    }

    @AfterEach
    void stopThreads() {
        threads.shutdownNow();
    }

    @ParameterizedTest
    @EnumSource(GitHubInstallationAccountKind.class)
    void shouldFinishAnAdoptionAndAnErasureOfItsAccountThatStartsAfterTheAdmission(GitHubInstallationAccountKind kind)
            throws Exception {
        long providerId = Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId());
        var person = new PersonIdentity(providerId, Long.toString(ACCOUNT_ID), null);
        CountDownLatch admitted = new CountDownLatch(1);
        CountDownLatch erasureWaits = new CountDownLatch(1);
        AtomicInteger adoptionBackend = new AtomicInteger();
        Future<?> adoption = threads.submit(() -> transactions.executeWithoutResult(status -> {
            assertThat(requests.admit(ACCOUNT_ID, kind)).isTrue();
            adoptionBackend.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
            admitted.countDown();
            await(erasureWaits);
            // What provisioning takes first: the source-provider namespace of the new workspace.
            copies.holdForCapture();
        }));
        try {
            assertThat(admitted.await(30, SECONDS)).isTrue();
            Future<?> erasure = threads.submit(() -> transactions.executeWithoutResult(status -> {
                copies.holdForErasure();
                fence.holdForErasure(List.of(person));
            }));
            awaitASessionBlockedBy(adoptionBackend.get(), erasure);
            erasureWaits.countDown();

            adoption.get(30, SECONDS);
            erasure.get(30, SECONDS);
        } finally {
            erasureWaits.countDown();
        }
    }

    private void awaitASessionBlockedBy(int backend, Future<?> contender) throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
        while (Instant.now().isBefore(deadline)) {
            assertThat(contender.isDone())
                    .as("the erasure must wait for the admitted adoption")
                    .isFalse();
            Integer blocked = jdbc.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))",
                    Integer.class,
                    backend);
            if (blocked != null && blocked > 0) return;
            Thread.sleep(20); // NOPMD - poll interval of a bounded wait
        }
        throw new AssertionError("The erasure never waited for the adoption");
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(30, SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }
}
