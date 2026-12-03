package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.awaitility.Awaitility;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

final class MentorAttemptLeaseWait {
    private MentorAttemptLeaseWait() {}

    /** The other transaction holds the attempt row. */
    static void assertRefused(JdbcTemplate owner, UUID attempt, String action, Supplier<Boolean> check)
            throws Exception {
        assertRefused(
                owner,
                attempt,
                action,
                () -> owner.queryForList("SELECT id FROM mentor_attempt WHERE id = ? FOR UPDATE", attempt),
                check);
    }

    /**
     * The other transaction takes the row that {@code hold} locks, and commits without a row change after the waiter
     * sees the lease run out.
     *
     * <p>The lease runs for 4 seconds: the setup must block the waiter in that time, and the test then waits for the
     * lapse. The statements under test read the database's {@code clock_timestamp()}, which a test cannot move, so a
     * wider window adds its full length to every run of each test that uses it.
     */
    static void assertRefused(JdbcTemplate owner, UUID attempt, String action, Runnable hold, Supplier<Boolean> check)
            throws Exception {
        Timestamp leasedUntil = owner.queryForObject("""
                UPDATE mentor_attempt SET leased_until = clock_timestamp() + interval '4 seconds'
                WHERE id = ? RETURNING leased_until
                """, Timestamp.class, attempt);
        var holder = HeldTransaction.holdIn(
                new TransactionTemplate(
                        new DataSourceTransactionManager(Objects.requireNonNull(owner.getDataSource()))),
                owner,
                hold);
        var waiting = CompletableFuture.supplyAsync(check);
        holder.commitAfter(waiting, () -> {
            assertThat(waiting).as("the %s waits for the held row", action).isNotDone();
            assertThat(owner.queryForObject(
                            "SELECT leased_until > clock_timestamp() FROM mentor_attempt WHERE id = ?",
                            Boolean.class,
                            attempt))
                    .as("the lease still runs when the %s starts to wait", action)
                    .isTrue();
            Awaitility.await()
                    .atMost(Duration.ofSeconds(5))
                    .until(() -> Boolean.TRUE.equals(owner.queryForObject(
                            "SELECT leased_until <= clock_timestamp() FROM mentor_attempt WHERE id = ?",
                            Boolean.class,
                            attempt)));
        });

        assertThat(waiting.get(30, TimeUnit.SECONDS))
                .as("the %s after the lease lapsed", action)
                .isFalse();
        assertThat(owner.queryForObject(
                        "SELECT leased_until FROM mentor_attempt WHERE id = ?", Timestamp.class, attempt))
                .isEqualTo(leasedUntil);
    }
}
