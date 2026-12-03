package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;
import org.aopalliance.intercept.MethodInterceptor;
import org.awaitility.Awaitility;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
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

    /**
     * A renew of the attempt's last claim extends its lease before the lease lapses, and commits only after a control
     * pass read the lapse without a lock. {@code control} runs the pass with the hook that it calls after its {@code
     * overdue} read, and returns what the pass settled. The renew uses the same 4-second window as {@link
     * #assertRefused(JdbcTemplate, UUID, String, Runnable, Supplier)}.
     */
    static int controlAfterRenew(
            JdbcTemplate owner,
            PlatformTransactionManager transactions,
            UUID attempt,
            Supplier<Boolean> renew,
            Function<Runnable, Integer> control)
            throws Exception {
        owner.update("""
                UPDATE mentor_attempt SET claims = ?, leased_until = clock_timestamp() + interval '4 seconds'
                WHERE id = ?
                """, MentorAttempt.MAX_CLAIMS, attempt);
        var renewing = HeldTransaction.holdIn(
                new TransactionTemplate(transactions),
                owner,
                () -> assertThat(renew.get()).as("the renew before the lapse").isTrue());
        try {
            Awaitility.await()
                    .atMost(Duration.ofSeconds(10))
                    .until(() -> Boolean.TRUE.equals(owner.queryForObject(
                            "SELECT leased_until <= clock_timestamp() FROM mentor_attempt WHERE id = ?",
                            Boolean.class,
                            attempt)));
            return control.apply(() -> commit(renewing));
        } finally {
            commit(renewing);
        }
    }

    /** The repository, with {@code after} run each time its {@code overdue} read has returned. */
    static <T> T afterOverdue(Class<T> type, T repository, Runnable after) {
        var proxy = new ProxyFactory();
        proxy.setTarget(repository);
        proxy.addInterface(type);
        proxy.addAdvice((MethodInterceptor) invocation -> {
            Object result = invocation.proceed();
            if (invocation.getMethod().getName().equals("overdue")) after.run();
            return result;
        });
        return type.cast(proxy.getProxy());
    }

    private static void commit(HeldTransaction held) {
        try {
            held.commitAfter(CompletableFuture.completedFuture(null));
        } catch (Exception failed) {
            throw new IllegalStateException(failed);
        }
    }
}
