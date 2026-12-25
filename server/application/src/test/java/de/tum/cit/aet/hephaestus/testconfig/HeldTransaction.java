package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A transaction that runs work on another thread and holds its locks until a second writer waits for it, so a test
 * drives two writers at once against PostgreSQL without a sleep.
 */
public final class HeldTransaction {

    private static final int PATIENCE_SECONDS = 20;

    private final int backendPid;
    private final CountDownLatch release;
    private final CompletableFuture<Void> done;
    private final JdbcTemplate jdbc;

    private HeldTransaction(int backendPid, CountDownLatch release, CompletableFuture<Void> done, JdbcTemplate jdbc) {
        this.backendPid = backendPid;
        this.release = release;
        this.done = done;
        this.jdbc = jdbc;
    }

    /** Runs {@code work} in a transaction on another thread and returns once it holds its locks. */
    public static HeldTransaction holdIn(TransactionTemplate transactions, JdbcTemplate jdbc, Runnable work) {
        return holdIn(transactions, jdbc, work, () -> {});
    }

    /** As {@link #holdIn}; {@code last} runs in the held transaction once it is released, before it commits. */
    public static HeldTransaction holdIn(
            TransactionTemplate transactions, JdbcTemplate jdbc, Runnable work, Runnable last) {
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Integer> holding = new CompletableFuture<>();
        // A thread of its own: a caller on the common pool would run a task of that pool itself while it waits below,
        // and
        // then wait for its own release.
        CompletableFuture<Void> done = CompletableFuture.runAsync(
                        () -> transactions.executeWithoutResult(status -> {
                            work.run();
                            holding.complete(Objects.requireNonNull(
                                    jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                            try {
                                assertThat(release.await(PATIENCE_SECONDS, TimeUnit.SECONDS))
                                        .isTrue();
                            } catch (InterruptedException interrupted) {
                                Thread.currentThread().interrupt();
                                throw new IllegalStateException(interrupted);
                            }
                            last.run();
                        }),
                        Thread::startVirtualThread)
                .whenComplete((ignored, failure) -> {
                    // Work that failed holds no locks. Its failure is the answer, not a wait that ends without one.
                    if (failure != null) holding.completeExceptionally(failure);
                });
        int pid = holding.orTimeout(PATIENCE_SECONDS, TimeUnit.SECONDS).join();
        return new HeldTransaction(pid, release, done, jdbc);
    }

    /**
     * Whether the session with {@code backendPid} waits for this transaction, directly or behind other sessions that
     * wait for it: a second writer that reached the same row first queues it behind that writer.
     */
    public boolean blocks(int backendPid) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                WITH RECURSIVE waits_for(pid) AS (
                    SELECT unnest(pg_blocking_pids(?))
                    UNION
                    SELECT unnest(pg_blocking_pids(waits_for.pid)) FROM waits_for
                )
                SELECT EXISTS (SELECT FROM waits_for WHERE pid = ?)
                """, Boolean.class, backendPid, this.backendPid));
    }

    /**
     * Waits until at least {@code sessions} sessions wait for this transaction, directly or one behind the other.
     * Sessions of other tests wait for locks too, and they do not count.
     */
    public void awaitBlocked(int sessions) {
        Awaitility.await().atMost(PATIENCE_SECONDS, TimeUnit.SECONDS).until(() -> {
            jdbc.execute("SELECT pg_stat_clear_snapshot()");
            var waiting = jdbc.query(
                    "SELECT pid FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'",
                    (row, number) -> row.getInt(1));
            return waiting.stream().filter(this::blocks).count() >= sessions;
        });
    }

    /** Commits once {@code other} waits for this transaction or has finished without it. */
    public void commitAfter(CompletableFuture<?> other) throws Exception {
        commitAfter(other, () -> {});
    }

    /** The statements that wait for this transaction's locks now. */
    public List<String> blockedStatements() {
        return jdbc.query(
                "SELECT query FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))",
                (row, number) -> Objects.requireNonNullElse(row.getString(1), ""),
                backendPid);
    }

    /** Inspects another writer while it waits, then releases this transaction even if the inspection fails. */
    public void commitAfter(CompletableFuture<?> other, Runnable whileBlocked) throws Exception {
        try {
            Awaitility.await().atMost(PATIENCE_SECONDS, TimeUnit.SECONDS).until(() -> {
                jdbc.execute("SELECT pg_stat_clear_snapshot()");
                return other.isDone()
                        || Boolean.TRUE.equals(jdbc.queryForObject(
                                "SELECT EXISTS (SELECT FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                                Boolean.class,
                                backendPid));
            });
            whileBlocked.run();
        } finally {
            release.countDown();
            done.get(PATIENCE_SECONDS, TimeUnit.SECONDS);
        }
    }
}
