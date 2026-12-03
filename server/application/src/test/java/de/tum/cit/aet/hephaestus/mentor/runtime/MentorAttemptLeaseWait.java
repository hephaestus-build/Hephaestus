package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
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
     * pass read the lapse without a lock. {@code control} runs the pass on a repository that {@link #watched} wraps
     * with the given {@link Seen}, and returns what the pass settled.
     *
     * <p>The lapse runs on the database clock: the renew's update needs the lease to still run, and while the renew
     * holds the row, no other writer can move the committed expiry. So the 4-second window, as in {@link
     * #assertRefused(JdbcTemplate, UUID, String, Runnable, Supplier)}, starts in the renew's own transaction, just
     * before the renew, and a slow start of that transaction cannot use it up.
     */
    static Controlled controlAfterRenew(
            JdbcTemplate owner,
            PlatformTransactionManager transactions,
            UUID attempt,
            Supplier<Boolean> renew,
            Function<Seen, Integer> control)
            throws Exception {
        var renewing = HeldTransaction.holdIn(new TransactionTemplate(transactions), owner, () -> {
            // The owner's own connection commits this at once, before the renew holds the row.
            owner.update("""
                    UPDATE mentor_attempt SET claims = ?, leased_until = clock_timestamp() + interval '4 seconds'
                    WHERE id = ?
                    """, MentorAttempt.MAX_CLAIMS, attempt);
            assertThat(renew.get()).as("the renew before the lapse").isTrue();
        });
        try {
            Awaitility.await()
                    .atMost(Duration.ofSeconds(10))
                    .until(() -> Boolean.TRUE.equals(owner.queryForObject(
                            "SELECT leased_until <= clock_timestamp() FROM mentor_attempt WHERE id = ?",
                            Boolean.class,
                            attempt)));
            var seen = new Seen(() -> commit(renewing));
            return new Controlled(control.apply(seen), seen);
        } finally {
            commit(renewing);
        }
    }

    /** What a control pass settled, and what it read through {@link #watched}. */
    record Controlled(int settled, Seen seen) {}

    /**
     * What a control pass read through {@link #watched}: the candidates of its {@code overdue} read, and how often it
     * read a request's rule again under the request lock ({@code overdueHeld}).
     */
    static final class Seen {
        private final Runnable afterOverdue;
        private final List<Object> candidates = new CopyOnWriteArrayList<>();
        private final AtomicInteger rechecks = new AtomicInteger();

        private Seen(Runnable afterOverdue) {
            this.afterOverdue = afterOverdue;
        }

        <R> List<R> candidates(Class<R> row) {
            return candidates.stream().map(row::cast).toList();
        }

        int rechecks() {
            return rechecks.get();
        }
    }

    /**
     * The repository, recording into {@code seen} what each {@code overdue} and {@code overdueHeld} read returned, and
     * running the hook of {@code seen} once each {@code overdue} read has returned.
     */
    static <T> T watched(Class<T> type, T repository, Seen seen) {
        var proxy = new ProxyFactory();
        proxy.setTarget(repository);
        proxy.addInterface(type);
        proxy.addAdvice((MethodInterceptor) invocation -> {
            Object result = invocation.proceed();
            String name = invocation.getMethod().getName();
            if (name.equals("overdue") && result instanceof List<?> rows) {
                seen.candidates.addAll(rows);
                seen.afterOverdue.run();
            } else if (name.equals("overdueHeld")) {
                seen.rechecks.incrementAndGet();
            }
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
