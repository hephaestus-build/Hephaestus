package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.auth.AccountPurger;
import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.core.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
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

/**
 * The store of agreed check-ins and their occurrences: one occurrence per check-in and due key, the owner policy, the
 * occurrence's key, a goal Forget and the person erasure. Nothing in production writes the rows yet, so the test writes
 * them as the bound owner.
 */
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
    void shouldRefuseASecondOccurrenceWithTheSameCheckInAndDueKey() {
        long owner = signup();
        UUID checkIn = checkIn(owner, null);
        occurrence(owner, checkIn, "2026-12-07");

        assertThatThrownBy(() -> occurrence(owner, checkIn, "2026-12-07"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_mentor_check_in_occurrence_due");

        occurrence(owner, checkIn, "2026-12-14");
        assertThat(as(owner, () -> dueKeys(checkIn))).containsExactlyInAnyOrder("2026-12-07", "2026-12-14");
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
    void shouldShowAForeignOwnerNoCheckInAndNoOccurrence() {
        long owner = signup();
        long other = signup();
        UUID checkIn = checkIn(owner, null);
        occurrence(owner, checkIn, "2026-12-07");

        as(other, () -> {
            assertThat(jdbc.queryForList("SELECT id FROM mentor_check_in WHERE id = ?", UUID.class, checkIn))
                    .isEmpty();
            assertThat(dueKeys(checkIn)).isEmpty();
            assertThat(jdbc.update("UPDATE mentor_check_in SET state = 'STOPPED' WHERE id = ?", checkIn))
                    .isZero();
            assertThat(jdbc.update("DELETE FROM mentor_check_in_occurrence WHERE check_in_id = ?", checkIn))
                    .isZero();
            return true;
        });
        assertThat(jdbc.queryForList("SELECT id FROM mentor_check_in WHERE id = ?", UUID.class, checkIn))
                .as("an unbound transaction reads nothing")
                .isEmpty();
        assertThat(as(owner, () -> state(checkIn))).containsExactly("ACTIVE");
        assertThat(as(owner, () -> dueKeys(checkIn))).containsExactly("2026-12-07");
        // PostgreSQL reports a policy refusal as SQLState 42501; its message is on the cause, not on Spring's wrapper.
        assertThatThrownBy(() -> checkInAs(other, owner, UUID.randomUUID(), null))
                .as("the owner policy refuses a check-in of another account")
                .rootCause()
                .hasMessageContaining("row-level security");
        assertThatThrownBy(() -> occurrenceAs(other, owner, checkIn, "2026-12-14"))
                .as("the owner policy refuses an occurrence of another account")
                .rootCause()
                .hasMessageContaining("row-level security");
    }

    /** A foreign key ignores row-level security, so the occurrence's key names the account. */
    @Test
    void shouldRefuseAnOccurrenceOfAnotherAccountsCheckIn() {
        long owner = signup();
        long other = signup();
        UUID checkIn = checkIn(owner, null);

        assertThatThrownBy(() -> occurrence(other, checkIn, "2026-12-07"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("sfk_mentor_check_in_occurrence_check_in");
    }

    @Test
    void shouldDeleteTheCheckInsAboutAGoalAndTheirOccurrencesWhenThePersonForgetsIt() {
        long owner = signup();
        long other = signup();
        UUID goal = saveGoal(owner, 0);
        UUID about = checkIn(owner, goal);
        occurrence(owner, about, "2026-12-07");
        UUID plain = checkIn(owner, null);
        occurrence(owner, plain, "2026-12-07");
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
        assertThat(as(owner, () -> dueKeys(about))).isEmpty();
        assertThat(as(owner, () -> state(plain)))
                .as("a check-in about no goal stays")
                .containsExactly("ACTIVE");
        assertThat(as(owner, () -> dueKeys(plain))).containsExactly("2026-12-07");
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
    void shouldLeaveNoCheckInAndNoOccurrenceAfterThePersonErasure() {
        long owner = signup();
        long other = signup();
        UUID goal = saveGoal(owner, 0);
        UUID about = checkIn(owner, goal);
        occurrence(owner, about, "2026-12-07");
        UUID plain = checkIn(owner, null);
        occurrence(owner, plain, "2026-12-07");
        UUID kept = checkIn(other, null);
        occurrence(other, kept, "2026-12-07");

        purger.purge(owner);

        assertThat(as(
                        owner,
                        () -> jdbc.queryForList(
                                "SELECT id FROM mentor_check_in WHERE account_id = ?", UUID.class, owner)))
                .isEmpty();
        assertThat(as(
                        owner,
                        () -> jdbc.queryForList(
                                "SELECT id FROM mentor_check_in_occurrence WHERE account_id = ?", UUID.class, owner)))
                .isEmpty();
        assertThat(as(other, () -> state(kept))).containsExactly("ACTIVE");
        assertThat(as(other, () -> dueKeys(kept))).containsExactly("2026-12-07");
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

    private void occurrence(long account, UUID checkIn, String dueKey) {
        occurrenceAs(account, account, checkIn, dueKey);
    }

    /** Writes an occurrence of {@code account} in a transaction bound to {@code bound}. */
    private void occurrenceAs(long bound, long account, UUID checkIn, String dueKey) {
        as(bound, () -> jdbc.update("""
                INSERT INTO mentor_check_in_occurrence(id, account_id, check_in_id, due_key, due_at, outcome, created_at)
                VALUES (gen_random_uuid(), ?, ?, ?, now(), 'NOTICE', now())
                """, account, checkIn, dueKey));
    }

    private List<@Nullable String> state(UUID checkIn) {
        return jdbc.queryForList("SELECT state FROM mentor_check_in WHERE id = ?", String.class, checkIn);
    }

    private List<@Nullable String> dueKeys(UUID checkIn) {
        return jdbc.queryForList(
                "SELECT due_key FROM mentor_check_in_occurrence WHERE check_in_id = ?", String.class, checkIn);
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
