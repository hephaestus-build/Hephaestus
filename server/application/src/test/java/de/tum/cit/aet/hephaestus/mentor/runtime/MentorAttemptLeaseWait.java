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
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;
import org.aopalliance.intercept.MethodInterceptor;
import org.awaitility.Awaitility;
import org.springframework.aop.framework.ProxyFactory;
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
     * <p>The lease runs for 1.5 seconds: the setup must block the waiter in that time, and the test then waits for the
     * lapse. The statements under test read the database's {@code clock_timestamp()}, which a test cannot move, so a
     * wider window adds its full length to every run of each test that uses it.
     */
    static void assertRefused(JdbcTemplate owner, UUID attempt, String action, Runnable hold, Supplier<Boolean> check)
            throws Exception {
        Timestamp leasedUntil = owner.queryForObject("""
                UPDATE mentor_attempt SET leased_until = clock_timestamp() + interval '1500 milliseconds'
                WHERE id = ? RETURNING leased_until
                """, Timestamp.class, attempt);
        var holder = HeldTransaction.holdIn(
                new TransactionTemplate(
                        new DataSourceTransactionManager(Objects.requireNonNull(owner.getDataSource()))),
                owner,
                hold);
        var waiting = CompletableFuture.supplyAsync(check, Thread::startVirtualThread);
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
     * The attempt's last claim has a lease that already lapsed, and a held fixture transaction stands in for a renew's
     * write: it holds the request and then the attempt, as a claim, a renew and a commit take them, and extends the
     * lease without a commit. {@code control} runs a control pass on a repository that {@link #watched} wraps with the
     * given {@link Seen}, and returns what the pass settled. The fixture commits right after the pass's {@code overdue}
     * read, so the pass reads the lapse without a lock and takes the request only after the extension committed. The
     * control pass is under test, not the renew, so the lapse is set, not waited for.
     */
    static Controlled controlAfterExtension(
            JdbcTemplate owner, UUID request, UUID attempt, Function<Seen, Integer> control) throws Exception {
        owner.update("""
                UPDATE mentor_attempt SET claims = ?, leased_until = clock_timestamp() - interval '1 second'
                WHERE id = ?
                """, MentorAttempt.MAX_CLAIMS, attempt);
        var extendedUntil = new AtomicReference<Timestamp>();
        var extending = HeldTransaction.holdIn(
                new TransactionTemplate(
                        new DataSourceTransactionManager(Objects.requireNonNull(owner.getDataSource()))),
                owner,
                () -> {
                    owner.queryForList("SELECT id FROM mentor_request WHERE id = ? FOR SHARE", request);
                    owner.queryForList("SELECT id FROM mentor_attempt WHERE id = ? FOR NO KEY UPDATE", attempt);
                    extendedUntil.set(Objects.requireNonNull(owner.queryForObject("""
                            UPDATE mentor_attempt SET leased_until = clock_timestamp() + interval '2 minutes'
                            WHERE id = ? RETURNING leased_until
                            """, Timestamp.class, attempt)));
                });
        try {
            var seen = new Seen(() -> commit(extending));
            int settled = control.apply(seen);
            return new Controlled(settled, seen, Objects.requireNonNull(extendedUntil.get()));
        } finally {
            commit(extending);
        }
    }

    /** What a control pass settled, what it read through {@link #watched}, and the lease that the fixture extended. */
    record Controlled(int settled, Seen seen, Timestamp extendedUntil) {}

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
