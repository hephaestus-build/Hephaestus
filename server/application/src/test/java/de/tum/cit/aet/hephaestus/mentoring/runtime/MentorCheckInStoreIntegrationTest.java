package de.tum.cit.aet.hephaestus.mentoring.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountPurger;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The owner policy, request key, goal Forget and erasure for agreed check-ins. */
class MentorCheckInStoreIntegrationTest extends RealAuthIntegrationTest {
    private static final String GOAL = "/user/personal-goal";

    @Autowired
    private WebTestClient client;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private HephaestusJwtIssuer issuer;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private AccountPurger purger;

    @Test
    void shouldExposeNeitherCheckInsNorFirstAgreements() {
        String bearer = token(signup());
        for (String path : List.of("/user/check-ins", "/user/first-agreement")) {
            client.get()
                    .uri(path)
                    .headers(headers -> headers.setBearerAuth(bearer))
                    .exchange()
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }
    }

    @Test
    void shouldRefuseASecondCheckInForTheSameCreateRequestOfOneAccount() {
        long owner = signup();
        long other = signup();
        UUID request = UUID.randomUUID();
        checkIn(owner, request, null);

        assertThatThrownBy(() -> checkIn(owner, request, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_mentor_check_in_request");
        checkIn(other, request, null);
    }

    @Test
    void shouldShowAForeignOwnerNoCheckIn() {
        long owner = signup();
        long other = signup();
        UUID checkIn = checkIn(owner, null);

        as(other, () -> {
            assertThat(jdbc.queryForList("SELECT id FROM mentor_check_in WHERE id = ?", UUID.class, checkIn))
                    .isEmpty();
            assertThat(jdbc.update("UPDATE mentor_check_in SET state = 'STOPPED' WHERE id = ?", checkIn))
                    .isZero();
            return true;
        });
        assertThat(jdbc.queryForList("SELECT id FROM mentor_check_in WHERE id = ?", UUID.class, checkIn))
                .as("an unbound transaction reads nothing")
                .isEmpty();
        assertThat(as(owner, () -> state(checkIn))).containsExactly("ACTIVE");
        // PostgreSQL reports a policy refusal as SQLState 42501; its message is on the cause, not on Spring's wrapper.
        assertThatThrownBy(() -> checkInAs(other, owner, UUID.randomUUID(), null))
                .as("the owner policy refuses a check-in of another account")
                .rootCause()
                .hasMessageContaining("row-level security");
    }

    @Test
    void shouldDeleteTheCheckInsAboutAGoalWhenThePersonForgetsIt() {
        long owner = signup();
        long other = signup();
        UUID goal = saveGoal(owner, 0);
        UUID about = checkIn(owner, goal);
        UUID plain = checkIn(owner, null);
        UUID othersGoal = saveGoal(other, 0);
        UUID othersAbout = checkIn(other, othersGoal);

        // An edit keeps the goal, so the check-in about it stays.
        save(token(owner), 1, "Explain the reason for one review comment.")
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        assertThat(as(owner, () -> state(about))).containsExactly("ACTIVE");

        forget(token(owner), 2).expectStatus().isOk().expectBody(Void.class);

        assertThat(as(owner, () -> state(about))).isEmpty();
        assertThat(as(owner, () -> state(plain)))
                .as("a check-in about no goal stays")
                .containsExactly("ACTIVE");
        assertThat(as(other, () -> state(othersAbout)))
                .as("another account's check-in stays")
                .containsExactly("ACTIVE");

        // A new goal after the Forget has a new id, and a check-in can follow it up.
        UUID next = saveGoal(owner, 3);
        assertThat(next).isNotEqualTo(goal);
        UUID followUp = checkIn(owner, next);
        assertThat(as(owner, () -> state(followUp))).containsExactly("ACTIVE");
    }

    @Test
    void shouldLeaveNoCheckInAfterThePersonErasure() {
        long owner = signup();
        long other = signup();
        UUID goal = saveGoal(owner, 0);
        checkIn(owner, goal);
        checkIn(owner, null);
        UUID kept = checkIn(other, null);

        purger.purge(owner);

        assertThat(as(
                        owner,
                        () -> jdbc.queryForList(
                                "SELECT id FROM mentor_check_in WHERE account_id = ?", UUID.class, owner)))
                .isEmpty();
        assertThat(as(other, () -> state(kept))).containsExactly("ACTIVE");
    }

    private UUID checkIn(long account, @Nullable UUID goal) {
        return checkIn(account, UUID.randomUUID(), goal);
    }

    private UUID checkIn(long account, UUID request, @Nullable UUID goal) {
        return checkInAs(account, account, request, goal);
    }

    /** Writes a check-in of {@code account} in a transaction bound to {@code bound}. */
    private UUID checkInAs(long bound, long account, UUID request, @Nullable UUID goal) {
        UUID id = UUID.randomUUID();
        as(bound, () -> jdbc.update("""
                INSERT INTO mentor_check_in(id, account_id, request_id, goal_id, weekday, local_time, time_zone, state,
                    revision, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'MONDAY', '09:00', 'Europe/Berlin', 'ACTIVE', 1, now(), now())
                """, id, account, request, goal));
        return id;
    }

    private List<@Nullable String> state(UUID checkIn) {
        return jdbc.queryForList("SELECT state FROM mentor_check_in WHERE id = ?", String.class, checkIn);
    }

    private <T> T as(long account, Supplier<T> work) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            owners.ofJob(account);
            return work.get();
        }));
    }

    private UUID saveGoal(long account, long revision) {
        save(token(account), revision, "Give more specific review feedback.")
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        return as(
                account,
                () -> Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT goal_id FROM personal_goal WHERE account_id = ?", UUID.class, account)));
    }

    private WebTestClient.ResponseSpec save(String token, long revision, String words) {
        return client.put()
                .uri(GOAL)
                .headers(headers -> headers.setBearerAuth(token))
                .bodyValue(Map.of("revision", revision, "words", words))
                .exchange();
    }

    private WebTestClient.ResponseSpec forget(String token, long revision) {
        return client.delete()
                .uri(GOAL + "?revision=" + revision)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    private long signup() {
        return Objects.requireNonNull(
                accounts.save(new Account("Check-in owner")).getId());
    }

    private String token(long account) {
        return issuer.issue(account, TokenConstraints.session(null, Instant.now()), null)
                .value();
    }
}
