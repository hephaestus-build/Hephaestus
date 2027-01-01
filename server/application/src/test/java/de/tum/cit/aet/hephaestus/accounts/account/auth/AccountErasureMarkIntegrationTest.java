package de.tum.cit.aet.hephaestus.accounts.account.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.AccountDeletion;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.LongConsumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The account side of an erasure that privacy admits: the account row and its tokens change in the caller's
 * transaction, through {@link AccountDeletion}. Each case reads the rows it created.
 */
class AccountErasureMarkIntegrationTest extends BaseIntegrationTest {

    private final Instant earlier = Instant.now().minus(Duration.ofDays(2)).truncatedTo(ChronoUnit.MICROS);

    @Autowired
    private AccountDeletion deletion;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IssuedJwtRepository tokens;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    private TransactionTemplate tx;

    @BeforeEach
    void transactions() {
        tx = new TransactionTemplate(transactions);
    }

    @Test
    void shouldMarkTheAccountAtTheTransactionTimeAndRevokeOnlyItsTokensWhenAnAdministratorErasesIt() {
        long person = account("Erased by an administrator", "ACTIVE", null);
        long other = account("Other account", "ACTIVE", null);
        UUID token = token(person);
        UUID untouched = token(other);
        var before = row(person);
        var otherBefore = row(other);

        Instant at = inTransaction(deletion::startErasure, person);

        assertThat(row(person)).isEqualTo(new Row("DELETING", at, before.version() + 1));
        assertThat(revocation(token)).isEqualTo("ACCOUNT_DELETED");
        assertThat(row(other)).isEqualTo(otherBefore);
        assertThat(revocation(untouched)).isNull();
    }

    @Test
    void shouldStampTheDeletionTimeAgainWhenAnAdministratorErasesADeletingAccount() {
        long person = account("Already deleting", "DELETING", earlier);
        UUID token = token(person);
        var before = row(person);

        Instant at = inTransaction(deletion::startErasure, person);

        assertThat(row(person)).isEqualTo(new Row("DELETING", at, before.version() + 1));
        assertThat(revocation(token)).isEqualTo("ACCOUNT_DELETED");
    }

    @Test
    void shouldLeaveADeletedAccountButStillRevokeItsTokensWhenAnAdministratorErasesIt() {
        long person = account("Already deleted", "DELETED", earlier);
        UUID token = token(person);
        var before = row(person);

        inTransaction(deletion::startErasure, person);

        assertThat(row(person)).isEqualTo(before);
        assertThat(revocation(token))
                .as("the administrator's erasure revokes even when no account row changed")
                .isEqualTo("ACCOUNT_DELETED");
    }

    @Test
    void shouldMarkTheAccountOnceAndRevokeItsTokensWhenAPurgeOrRestoreAdmitsTheErasure() {
        long person = account("Purged directly", "ACTIVE", null);
        UUID token = token(person);
        var before = row(person);

        Instant at = inTransaction(deletion::startErasureOnce, person);

        assertThat(row(person)).isEqualTo(new Row("DELETING", at, before.version() + 1));
        assertThat(revocation(token)).isEqualTo("ACCOUNT_DELETED");

        UUID later = token(person);
        inTransaction(deletion::startErasureOnce, person);

        assertThat(row(person))
                .as("a repeated admission keeps the first deletion time and version")
                .isEqualTo(new Row("DELETING", at, before.version() + 1));
        assertThat(revocation(later))
                .as("a repeated admission changed no row, so it revokes nothing")
                .isNull();
    }

    @Test
    void shouldKeepAnEarlierDeletionTimeWhenAPurgeOrRestoreAdmitsTheErasure() {
        long person = account("Blocked with an earlier deletion time", "BLOCKED", earlier);
        UUID token = token(person);
        var before = row(person);

        inTransaction(deletion::startErasureOnce, person);

        assertThat(row(person)).isEqualTo(new Row("DELETING", earlier, before.version() + 1));
        assertThat(revocation(token)).isEqualTo("ACCOUNT_DELETED");
    }

    @Test
    void shouldLeaveADeletingOrDeletedAccountAndItsTokensWhenAPurgeOrRestoreAdmitsTheErasure() {
        for (String status : List.of("DELETING", "DELETED")) {
            long person = account("Already " + status, status, earlier);
            UUID token = token(person);
            var before = row(person);

            inTransaction(deletion::startErasureOnce, person);

            assertThat(row(person)).as(status).isEqualTo(before);
            assertThat(revocation(token)).as(status).isNull();
        }
    }

    @Test
    void shouldLeaveTheAccountAndItsTokensWhenTheAdmittingTransactionRollsBack() {
        Map<String, LongConsumer> marks =
                Map.of("startErasure", deletion::startErasure, "startErasureOnce", deletion::startErasureOnce);
        marks.forEach((name, mark) -> {
            long person = account("Rolled back " + name, "ACTIVE", null);
            UUID token = token(person);
            var before = row(person);

            tx.executeWithoutResult(status -> {
                mark.accept(person);
                status.setRollbackOnly();
            });

            assertThat(row(person)).as(name).isEqualTo(before);
            assertThat(revocation(token)).as(name).isNull();
        });
    }

    @Test
    void shouldLeaveAPendingAccountChangeUnflushedWhenTheMarkRuns() {
        Map<String, LongConsumer> marks =
                Map.of("startErasure", deletion::startErasure, "startErasureOnce", deletion::startErasureOnce);
        marks.forEach((name, mark) -> {
            long person = account("Marked by " + name, "ACTIVE", null);
            long other = account("Pending before " + name, "ACTIVE", null);

            tx.executeWithoutResult(status -> {
                accounts.findById(other).orElseThrow().setDisplayName("Pending after " + name);

                mark.accept(person);

                // JdbcTemplate reads on the transaction's connection and never flushes the persistence context.
                // The marked row proves the connection. The pending row proves that the mark did not flush.
                assertThat(row(person).status()).as(name).isEqualTo("DELETING");
                assertThat(displayName(other)).as(name).isEqualTo("Pending before " + name);

                // The change is still pending: a mark that clears the persistence context would lose it.
                accounts.flush();
                assertThat(displayName(other)).as(name).isEqualTo("Pending after " + name);
                status.setRollbackOnly();
            });
        });
    }

    @Test
    void shouldRefuseToMarkTheAccountOutsideTheAdmittingTransaction() {
        long person = account("No transaction", "ACTIVE", null);
        UUID token = token(person);
        var before = row(person);

        assertThatThrownBy(() -> deletion.startErasure(person)).isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> deletion.startErasureOnce(person))
                .isInstanceOf(IllegalTransactionStateException.class);

        assertThat(row(person)).isEqualTo(before);
        assertThat(revocation(token)).isNull();
    }

    /** Runs the mark in one transaction and returns that transaction's database time. */
    private Instant inTransaction(LongConsumer mark, long account) {
        return Objects.requireNonNull(tx.execute(status -> {
            Instant at = Objects.requireNonNull(jdbc.queryForObject("SELECT now()", Timestamp.class))
                    .toInstant();
            mark.accept(account);
            return at;
        }));
    }

    private long account(String name, String status, @Nullable Instant deletedAt) {
        long id =
                Objects.requireNonNull(accounts.saveAndFlush(new Account(name)).getId());
        jdbc.update(
                "UPDATE account SET status = ?, deleted_at = ? WHERE id = ?",
                status,
                deletedAt == null ? null : Timestamp.from(deletedAt),
                id);
        return id;
    }

    private UUID token(long account) {
        UUID jti = UUID.randomUUID();
        tokens.saveAndFlush(
                new IssuedJwt(jti, account, Instant.now(), Instant.now().plus(Duration.ofHours(1))));
        return jti;
    }

    private record Row(String status, @Nullable Instant deletedAt, long version) {}

    private Row row(long account) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT status, deleted_at, version FROM account WHERE id = ?",
                (rs, n) -> {
                    Timestamp deletedAt = rs.getTimestamp(2);
                    return new Row(
                            Objects.requireNonNull(rs.getString(1)),
                            deletedAt == null ? null : deletedAt.toInstant(),
                            rs.getLong(3));
                },
                account));
    }

    private String displayName(long account) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT display_name FROM account WHERE id = ?", String.class, account));
    }

    /** The revocation reason of the token, or null while it is not revoked. */
    private @Nullable String revocation(UUID jti) {
        List<@Nullable String> reasons = jdbc.queryForList(
                "SELECT CASE WHEN revoked_at IS NULL THEN NULL ELSE revoked_reason END FROM issued_jwt WHERE jti = ?",
                String.class,
                jti);
        return reasons.getFirst();
    }
}
