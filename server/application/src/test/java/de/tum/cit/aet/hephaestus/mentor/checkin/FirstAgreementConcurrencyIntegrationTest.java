package de.tum.cit.aet.hephaestus.mentor.checkin;

import static org.assertj.core.api.Assertions.assertThat;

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
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A first agreement save takes its locks in erasure's order: the account's identities, then the account row, then the
 * check-in create lock. A save that races an erasure or another save therefore waits instead of deadlocking.
 */
class FirstAgreementConcurrencyIntegrationTest extends RealAuthIntegrationTest {
    private static final String FIRST_AGREEMENT = "/user/first-agreement";
    private static final String CHECK_INS = "/user/check-ins";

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
        var status = new AtomicReference<@Nullable String>();
        var eraser = HeldTransaction.holdIn(
                new TransactionTemplate(transactions),
                jdbc,
                () -> fence.holdForErasure(List.of(identity)),
                () -> status.set(statusForErasure(accountId)));
        var saver = CompletableFuture.supplyAsync(() -> answer(token), Thread::startVirtualThread);

        eraser.commitAfter(saver, () -> assertThat(saver).isNotDone());

        assertThat(status.get()).isEqualTo("ACTIVE");
        assertThat(saver.get(20, TimeUnit.SECONDS).weeklyReflection()).isNotNull();
        assertThat(list(token)).hasSize(1);
    }

    /** Two saves of one account wait on the account row in turn; the second finds the first one's reflection. */
    @Test
    void shouldKeepOneReflectionWhenTwoSavesRace() throws Exception {
        var account = accounts.save(new Account("First agreement save race"));
        long accountId = Objects.requireNonNull(account.getId());
        link(account);
        String token = token(accountId);
        var blocker = holdTheRow(accountId);
        var first = CompletableFuture.supplyAsync(() -> answer(token), Thread::startVirtualThread);
        var second = CompletableFuture.supplyAsync(() -> answer(token), Thread::startVirtualThread);

        blocker.commitAfter(CompletableFuture.anyOf(first, second), () -> blocker.awaitBlocked(2));

        UUID firstReflection = Objects.requireNonNull(
                        first.get(20, TimeUnit.SECONDS).weeklyReflection())
                .id();
        UUID secondReflection = Objects.requireNonNull(
                        second.get(20, TimeUnit.SECONDS).weeklyReflection())
                .id();
        assertThat(secondReflection).isEqualTo(firstReflection);
        assertThat(list(token)).hasSize(1);
    }

    /**
     * An identity is linked after the save scanned the account's identities and before it holds the account row, and
     * an erasure of that identity holds its lock and queues for the row behind the save. The reflection write uses the
     * save's one admission, so the save finishes and the erasure then takes the row. A second identity scan after the
     * row lock would find the new identity and wait on the erasure's lock while the erasure waits for the row.
     */
    @Test
    void shouldWriteTheReflectionOnItsOneAdmissionWhenAnIdentityIsLinkedMeanwhile() throws Exception {
        var account = accounts.save(new Account("First agreement late link"));
        long accountId = Objects.requireNonNull(account.getId());
        link(account);
        String token = token(accountId);
        var late = new CompletableFuture<PersonIdentity>();
        var erasureHolds = new CountDownLatch(1);
        CompletableFuture<String> eraser = late.thenApplyAsync(
                identity -> Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
                    fence.holdForErasure(List.of(identity));
                    erasureHolds.countDown();
                    return statusForErasure(accountId);
                })),
                Thread::startVirtualThread);
        var blocker = holdTheRow(accountId);
        var saver = CompletableFuture.supplyAsync(() -> answer(token), Thread::startVirtualThread);

        blocker.commitAfter(saver, () -> {
            assertThat(saver).isNotDone();
            late.complete(link(account));
            waitFor(erasureHolds);
            blocker.awaitBlocked(2);
        });

        assertThat(saver.get(20, TimeUnit.SECONDS).weeklyReflection()).isNotNull();
        assertThat(eraser.get(20, TimeUnit.SECONDS)).isEqualTo("ACTIVE");
        assertThat(list(token)).hasSize(1);
    }

    private FirstAgreementAnswerDTO answer(String token) {
        var schedule = new LinkedHashMap<String, Object>();
        schedule.put("weekday", DayOfWeek.FRIDAY.name());
        schedule.put("localTime", "16:00");
        schedule.put("timeZone", "Europe/Berlin");
        // The request waits on purpose while a test holds a lock, longer than the client's default timeout.
        return Objects.requireNonNull(client.mutate()
                .responseTimeout(Duration.ofSeconds(30))
                .build()
                .put()
                .uri(FIRST_AGREEMENT)
                .headers(headers -> headers.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("weeklyReflection", schedule))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(FirstAgreementAnswerDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private List<CheckInDTO> list(String token) {
        return Objects.requireNonNull(client.get()
                .uri(CHECK_INS)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<List<CheckInDTO>>() {})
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

    private HeldTransaction holdTheRow(long account) {
        return HeldTransaction.holdIn(new TransactionTemplate(transactions), jdbc, () -> statusForErasure(account));
    }

    /** Takes the account row as an erasure does after its hold. */
    private String statusForErasure(long account) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT status FROM account WHERE id=? FOR NO KEY UPDATE", String.class, account));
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
