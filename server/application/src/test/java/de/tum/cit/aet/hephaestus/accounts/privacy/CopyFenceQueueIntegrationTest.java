package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The place of an erasure in the queue of the one copy fence of the instance. The tests hold the fence for the two
 * seconds that a request waits for it, and count its waiters, so an erasure or a capture of another test would change
 * their result, and they would change its result.
 */
@Isolated("the tests hold the one copy fence of the instance and count who waits for it")
class CopyFenceQueueIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ApplicationContext beans;

    @Autowired
    private PersonDataRequestRepository requests;

    @Autowired
    private AccountDeletion deletion;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PersonRemovals removals;

    @Autowired
    private WebTestClient client;

    private PersonDataService personData;
    private TransactionTemplate transactions;
    private long account;

    @BeforeEach
    void anAccount() {
        personData = TestErasure.of(beans).only("user").build();
        transactions = new TransactionTemplate(transactionManager);
        account = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Person in the queue")).getId());
    }

    @Test
    void shouldReturnPromptlyWhenACaptureHoldsTheCopyFence() {
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SELECT pg_advisory_xact_lock_shared(2165, 1)");
            client.mutate()
                    .responseTimeout(Duration.ofSeconds(4))
                    .build()
                    .delete()
                    .uri("/user")
                    .header("X-Confirm-Delete", Long.toString(account))
                    .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                    .exchange()
                    .expectStatus()
                    .isEqualTo(409);
        });

        assertThat(accounts.findById(account).orElseThrow().getStatus()).isEqualTo(Account.Status.ACTIVE);
        assertThat(removals.removedAccounts(Set.of(account))).isEmpty();
        assertThat(jdbc.queryForList(
                        "SELECT kind FROM privacy_journal WHERE refs->>'accountId' = ?",
                        String.class,
                        Long.toString(account)))
                .as("a refused deletion leaves no fact for the bucket")
                .isEmpty();
    }

    /** A capture copies the person's data while it holds the fence, so the pass erases only after the capture ended. */
    @Test
    void shouldEraseNothingUntilTheCaptureThatHoldsTheCopyFenceEnds() throws Exception {
        UUID request = admit();
        ErasureFixtures.pastTheOpenWrites(jdbc, request);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var capture = HeldTransaction.holdIn(
                    transactions, jdbc, () -> jdbc.execute("SELECT pg_advisory_xact_lock_shared(2165,1)"));
            var pass = executor.submit(() -> personData.run(request));
            try {
                awaitFenceWaiters(1);
                assertThat(request(request).getState()).isEqualTo(PersonDataRequest.State.ERASING);
            } finally {
                commit(capture);
            }
            pass.get(30, TimeUnit.SECONDS);
        }

        assertThat(request(request).getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    /**
     * The pass reads the stopped request, so it begins no wait, and then queues for the copy fence behind a Resume. The
     * Resume starts a new wait. The pass must not select again without it, also when another pass has begun it.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldNotSelectAgainBeforeTheWaitOfAResumeThatCameWhileThePassQueuedForTheFence(boolean begun)
            throws Exception {
        UUID request = admit();
        jdbc.update(
                "UPDATE person_data_request SET state='FAILED',failure_code=? WHERE id=?",
                PersonDataOpenWrites.NOT_ENDED,
                request);
        long administrator = administrator();
        Runnable capture = () -> jdbc.execute("SELECT pg_advisory_xact_lock_shared(2165,1)");
        var writer = HeldTransaction.holdIn(
                transactions, jdbc, () -> jdbc.queryForObject("SELECT pg_current_xact_id()::text", String.class));
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = HeldTransaction.holdIn(transactions, jdbc, capture);
            var resume = executor.submit(() -> personData.requestErasure(request, administrator, false, false));
            awaitFenceWaiters(1);
            var second = executor.submit(() -> HeldTransaction.holdIn(transactions, jdbc, capture));
            awaitFenceWaiters(2);
            var pass = executor.submit(() -> personData.run(request));
            awaitFenceWaiters(3);
            commit(first);
            resume.get(30, TimeUnit.SECONDS);
            // The second capture keeps the pass from the fence.
            var capturing = second.get(30, TimeUnit.SECONDS);
            // It meets the open writer, so it only begins the wait.
            if (begun)
                TestErasure.of(beans)
                        .only("user")
                        .firstLook(Duration.ofMillis(100))
                        .build()
                        .run(request);
            assertThat(request(request).getOpenWritesBound() != null).isEqualTo(begun);
            commit(capturing);
            pass.get(30, TimeUnit.SECONDS);

            assertThat(request(request).getState()).isEqualTo(PersonDataRequest.State.ERASING);
            assertThat(request(request).getSelectedAgainAt()).isNull();
        } finally {
            commit(writer);
        }

        personData.run(request);
        assertThat(request(request).getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    /** Until that many sessions wait for the copy fence. PostgreSQL grants it in the order of the requests. */
    private void awaitFenceWaiters(int sessions) {
        await().atMost(Duration.ofSeconds(10))
                .pollInterval(Duration.ofMillis(20))
                .until(() -> Objects.equals(
                        sessions,
                        jdbc.queryForObject(
                                "SELECT count(*) FROM pg_locks WHERE NOT granted AND locktype='advisory'"
                                        + " AND classid=2165 AND objid=1 AND database=(SELECT oid FROM pg_database"
                                        + " WHERE datname=current_database())",
                                Integer.class)));
    }

    private UUID admit() {
        return Objects.requireNonNull(transactions.execute(status -> {
            UUID request = Objects.requireNonNull(personData.admitAccountErasure(account))
                    .getId();
            deletion.startErasureOnce(account);
            return request;
        }));
    }

    private static void commit(HeldTransaction held) throws Exception {
        held.commitAfter(CompletableFuture.completedFuture(null));
    }

    private long administrator() {
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        return Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
    }

    private PersonDataRequest request(UUID id) {
        return requests.findById(id).orElseThrow();
    }
}
