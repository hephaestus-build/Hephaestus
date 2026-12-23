package de.tum.cit.aet.hephaestus.mentor.checkin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A first agreement save takes its locks in erasure's order: the account's identities, then the account row. A save
 * that races an erasure therefore waits instead of deadlocking.
 */
class FirstAgreementConcurrencyIntegrationTest extends RealAuthIntegrationTest {
    private static final String FIRST_AGREEMENT = "/user/first-agreement";

    @Autowired
    private WebTestClient client;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private HephaestusJwtIssuer issuer;

    @Autowired
    private PersonDataWriteFence fence;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    /**
     * Erasure holds the identity, and the save waits for it before it touches the account row. Erasure then takes the
     * row, as {@code PersonDataService.admitAccount} does after its hold, and both finish. A save that locked the row
     * first would wait for the identity while erasure waits for the row: PostgreSQL would abort one of them.
     */
    @Test
    void shouldFinishBothWhenASaveRacesAnErasureOfALinkedIdentity() throws Exception {
        var account = accounts.save(new Account("First agreement erasure race"));
        long accountId = Objects.requireNonNull(account.getId());
        PersonIdentity identity = link(account);
        String token = token(accountId);
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var eraser = executor.submit(() -> new TransactionTemplate(transactions).execute(status -> {
                fence.holdForErasure(List.of(identity));
                held.countDown();
                waitFor(release);
                return jdbc.queryForObject(
                        "SELECT status FROM account WHERE id=? FOR NO KEY UPDATE", String.class, accountId);
            }));
            assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
            var saver = executor.submit(() -> answer(token));
            try {
                await().atMost(Duration.ofSeconds(10)).until(this::aBackendWaitsForAnAdvisoryLock);
            } finally {
                release.countDown();
            }

            assertThat(eraser.get(20, TimeUnit.SECONDS)).isEqualTo("ACTIVE");
            assertThat(saver.get(20, TimeUnit.SECONDS).answeredAt()).isNotNull();
        } finally {
            release.countDown();
        }
    }

    /**
     * An identity is linked after the save scanned the account's identities and before it holds the account row, and
     * an erasure of that identity holds its lock and queues for the row behind the save. The answer is written on the
     * save's one admission, so the save finishes and the erasure then takes the row. A second identity scan after the
     * row lock would find the new identity and wait on the erasure's lock while the erasure waits for the row.
     */
    @Test
    void shouldWriteTheAnswerOnItsOneAdmissionWhenAnIdentityIsLinkedMeanwhile() throws Exception {
        var account = accounts.save(new Account("First agreement late link"));
        long accountId = Objects.requireNonNull(account.getId());
        link(account);
        String token = token(accountId);
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var blocker = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT id FROM account WHERE id=? FOR NO KEY UPDATE", Long.class, accountId);
                held.countDown();
                waitFor(release);
            }));
            assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
            var saver = executor.submit(() -> answer(token));
            try {
                await().atMost(Duration.ofSeconds(10)).until(() -> backendsWaitingForARowLock() >= 1);
                PersonIdentity late = link(account);
                var erasureHolds = new CountDownLatch(1);
                var eraser = executor.submit(() -> new TransactionTemplate(transactions).execute(status -> {
                    fence.holdForErasure(List.of(late));
                    erasureHolds.countDown();
                    return jdbc.queryForObject(
                            "SELECT status FROM account WHERE id=? FOR NO KEY UPDATE", String.class, accountId);
                }));
                assertThat(erasureHolds.await(10, TimeUnit.SECONDS)).isTrue();
                await().atMost(Duration.ofSeconds(10)).until(() -> backendsWaitingForARowLock() >= 2);
                release.countDown();
                blocker.get(20, TimeUnit.SECONDS);

                assertThat(saver.get(20, TimeUnit.SECONDS).answeredAt()).isNotNull();
                assertThat(eraser.get(20, TimeUnit.SECONDS)).isEqualTo("ACTIVE");
            } finally {
                release.countDown();
            }
        }
    }

    private FirstAgreementAnswerDTO answer(String token) {
        // The request waits on purpose while a test holds a lock, longer than the client's default timeout.
        return Objects.requireNonNull(client.mutate()
                .responseTimeout(Duration.ofSeconds(30))
                .build()
                .put()
                .uri(FIRST_AGREEMENT)
                .headers(headers -> headers.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(FirstAgreementAnswerDTO.class)
                .returnResult()
                .getResponseBody());
    }

    /** Links a provider identity, so the save's write fence holds an identity lock that erasure also takes. */
    private PersonIdentity link(Account account) {
        String key = UUID.randomUUID().toString();
        var provider = providers.save(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://first-agreement-" + key + ".example.test"));
        long providerId = Objects.requireNonNull(provider.getId());
        var identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(providerId);
        identity.setProviderUserKey(key);
        identities.save(identity);
        return new PersonIdentity(providerId, key, null);
    }

    private boolean aBackendWaitsForAnAdvisoryLock() {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname = current_database()"
                        + " AND wait_event = 'advisory')",
                Boolean.class));
    }

    private int backendsWaitingForARowLock() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database()"
                        + " AND wait_event_type = 'Lock' AND wait_event IN ('transactionid', 'tuple')",
                Integer.class));
    }

    private static void waitFor(CountDownLatch latch) {
        try {
            if (!latch.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("Test release timed out");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    private String token(long account) {
        return issuer.issue(account, TokenConstraints.session(null, Instant.now()), null)
                .value();
    }
}
