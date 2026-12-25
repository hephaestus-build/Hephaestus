package de.tum.cit.aet.hephaestus.accounts.auth.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * The last-admin lockout guard in {@code AccountService}, over HTTP with the real security chain. It counts the active
 * administrators of the instance, so these cases need an instance that has no other one.
 *
 * <p>{@link #concurrentDemotionsCannotDrainTheRoleToZero} would fail if the {@code @Lock} were dropped: without it, two
 * admins demoting each other both read count==2 from their own snapshot and both commit, draining the role to zero.
 * (The two updates touch distinct rows, so {@code @Version} alone does not catch it — the {@code FOR UPDATE} over the
 * {@code (APP_ADMIN, ACTIVE)} set is what serializes them.)
 */
class LastAdministratorIntegrationTest extends RealAuthIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private HephaestusJwtIssuer jwtIssuer;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void concurrentDemotionsCannotDrainTheRoleToZero() throws Exception {
        Account adminA = persistAdmin("Admin A");
        Account adminB = persistAdmin("Admin B");
        assertThat(activeAdminCount()).isEqualTo(2L);

        // A demotes B and B demotes A at the same instant. The pessimistic write-lock over the
        // (APP_ADMIN, ACTIVE) set serializes them: exactly one wins (200), the loser re-reads count 1
        // and is rejected (409). Without the lock both would pass the guard and drain the role to zero.
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            Future<Integer> first = pool.submit(demote(tokenFor(adminA), persistedId(adminB.getId()), ready, go));
            Future<Integer> second = pool.submit(demote(tokenFor(adminB), persistedId(adminA.getId()), ready, go));
            ready.await(10, TimeUnit.SECONDS);
            go.countDown();

            int s1 = first.get(15, TimeUnit.SECONDS);
            int s2 = second.get(15, TimeUnit.SECONDS);
            assertThat(List.of(s1, s2)).containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }

        assertThat(activeAdminCount()).isEqualTo(1L);
    }

    @Test
    void shouldLetTheOnlyActiveAdminDemoteABlockedAdmin() {
        Account active = persistAdmin("Remaining Admin");
        Account blocked = persistAdmin("Blocked Admin");
        blocked.block();
        accountRepository.saveAndFlush(blocked);
        long blockedId = persistedId(blocked.getId());

        webTestClient
                .patch()
                .uri("/admin/users/{id}", blockedId)
                .headers(h -> h.setBearerAuth(tokenFor(active)))
                .bodyValue(Map.of("appRole", "USER"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(accountRepository.findById(blockedId).orElseThrow().getAppRole())
                .isEqualTo(Account.AppRole.USER);
        assertThat(accountRepository
                        .findById(persistedId(active.getId()))
                        .orElseThrow()
                        .getAppRole())
                .isEqualTo(Account.AppRole.APP_ADMIN);
    }

    @Test
    void shouldKeepAnActiveAdminWhenTwoAdminsBlockEachOtherAtOnce() throws Exception {
        Account adminA = persistAdmin("Blocking Admin A");
        Account adminB = persistAdmin("Blocking Admin B");
        long idA = persistedId(adminA.getId());
        long idB = persistedId(adminB.getId());
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            Future<Integer> first = pool.submit(block(tokenFor(adminA), idB, ready, go));
            Future<Integer> second = pool.submit(block(tokenFor(adminB), idA, ready, go));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            List<Integer> statuses = List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
            assertThat(statuses).contains(200);
            assertThat(statuses)
                    .filteredOn(status -> status != 200)
                    .singleElement()
                    .isIn(401, 403, 409);
        } finally {
            pool.shutdownNow();
        }

        assertThat(List.of(
                        accountRepository.findById(idA).orElseThrow().getStatus(),
                        accountRepository.findById(idB).orElseThrow().getStatus()))
                .containsExactlyInAnyOrder(Account.Status.ACTIVE, Account.Status.BLOCKED);
    }

    private Callable<Integer> block(String token, Long targetId, CountDownLatch ready, CountDownLatch go) {
        return () -> {
            ready.countDown();
            go.await(10, TimeUnit.SECONDS);
            return webTestClient
                    .patch()
                    .uri("/admin/users/{id}/status", targetId)
                    .headers(h -> h.setBearerAuth(token))
                    .bodyValue(Map.of("status", "BLOCKED"))
                    .exchange()
                    .returnResult(Void.class)
                    .getStatus()
                    .value();
        };
    }

    private Callable<Integer> demote(String token, Long targetId, CountDownLatch ready, CountDownLatch go) {
        return () -> {
            ready.countDown();
            go.await(10, TimeUnit.SECONDS);
            return webTestClient
                    .patch()
                    .uri("/admin/users/{id}", targetId)
                    .headers(h -> h.setBearerAuth(token))
                    .bodyValue(Map.of("appRole", "USER"))
                    .exchange()
                    .returnResult(Void.class)
                    .getStatus()
                    .value();
        };
    }

    private Account persistAdmin(String displayName) {
        Account account = new Account(displayName);
        account.setAppRole(Account.AppRole.APP_ADMIN);
        return accountRepository.save(account);
    }

    // Plain (non-locking) count for assertions. The production guard's query is @Lock(PESSIMISTIC_WRITE)
    // and so requires an active transaction, which this count does not need.
    private long activeAdminCount() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM account WHERE app_role = 'APP_ADMIN' AND status = 'ACTIVE'", Long.class));
    }

    private String tokenFor(Account account) {
        return jwtIssuer
                .issue(Objects.requireNonNull(account.getId()), TokenConstraints.session(null, Instant.now()), null)
                .value();
    }

    private static long persistedId(@Nullable Long id) {
        assertNotNull(id);
        return id;
    }
}
