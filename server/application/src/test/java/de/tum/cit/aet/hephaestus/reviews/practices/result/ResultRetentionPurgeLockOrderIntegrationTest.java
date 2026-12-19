package de.tum.cit.aet.hephaestus.reviews.practices.result;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.practices.adapter.PracticesWorkspacePurgeAdapter;
import de.tum.cit.aet.hephaestus.reviews.practices.model.Result;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Result retention and a workspace purge take review locks before result locks, each in id order, so neither waits for
 * the other in a cycle. Retention writes two kinds of review: those that recorded its results and those that cite them.
 */
class ResultRetentionPurgeLockOrderIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ResultRetentionService retention;

    @Autowired
    private PracticesWorkspacePurgeAdapter purge;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void shouldFinishRetentionAndThePurgeWhenTheyRunOnTheSameWorkspaceAtOnce() throws Exception {
        var scenario = data.scenario();
        long ws = scenario.workspace().getId();
        // PostgreSQL keeps microseconds and rounds, so a finer time could be stored after the end that reuses it.
        Instant recorded = Instant.now().minus(Duration.ofDays(2)).truncatedTo(ChronoUnit.MICROS);
        var created = new ArrayList<Result>();
        for (int i = 0; i < 3; i++) {
            var result = data.result(scenario, ResultOutcome.MET, recorded);
            data.end(result, recorded);
            created.add(result);
        }
        // Named by the id order of their reviews, the order in which both paths lock reviews.
        created.sort(Comparator.comparing(r -> r.getReviewId().toString()));
        Result citing = created.get(0);
        Result first = created.get(1);
        Result last = created.get(2);
        // The lowest review cites the result of the next one, as a review that reused it does. Its own result goes, so
        // retention locks this review only because it cites a result, never because it recorded one.
        jdbc.update(
                "UPDATE review_item SET state='REUSED',result_id=? WHERE review_id=? AND workspace_id=?",
                first.getId(),
                citing.getReviewId(),
                ws);
        jdbc.update("DELETE FROM result WHERE id=? AND workspace_id=?", citing.getId(), ws);

        var holder = new AtomicInteger();
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            // A third transaction holds the last review, so retention stops after its other review locks.
            var blocker = threads.submit(() -> transactions.executeWithoutResult(status -> {
                holder.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                jdbc.queryForList("SELECT id FROM review WHERE id=? FOR UPDATE", last.getReviewId());
                held.countDown();
                awaitRelease(release);
            }));
            assertThat(held.await(30, TimeUnit.SECONDS)).isTrue();
            Future<?> expired;
            Future<?> purged;
            try {
                expired = threads.submit(
                        () -> retention.purgeWorkspace(ws, Instant.now().minus(Duration.ofDays(1))));
                int retaining = awaitWaiter(holder.get(), holder.get(), holder.get());
                // The purge starts while retention holds its other review locks. The blocker lets go only once the
                // purge waits too: if the two took reviews and results in opposite orders, each would now wait for
                // the other.
                purged = threads.submit(
                        () -> transactions.executeWithoutResult(status -> purge.deleteWorkspaceData(ws)));
                awaitWaiter(retaining, holder.get(), retaining);
            } finally {
                release.countDown();
            }
            blocker.get(30, TimeUnit.SECONDS);
            expired.get(30, TimeUnit.SECONDS);
            purged.get(30, TimeUnit.SECONDS);
        }

        for (var table : List.of("result", "review"))
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE workspace_id=?", Long.class, ws))
                    .as(table)
                    .isZero();
    }

    /** Waits until a backend other than {@code except} waits for a lock that one of the two holders holds. */
    private int awaitWaiter(int except, int holder, int otherHolder) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            var waiters = jdbc.queryForList(
                    "SELECT pid FROM pg_stat_activity WHERE pid<>? AND pg_blocking_pids(pid) && ARRAY[?,?]",
                    Integer.class,
                    except,
                    holder,
                    otherHolder);
            if (!waiters.isEmpty()) return waiters.getFirst();
            Thread.sleep(20); // NOPMD - poll interval of a bounded wait
        }
        throw new AssertionError("no transaction waited for the held review");
    }

    private static void awaitRelease(CountDownLatch release) {
        try {
            if (!release.await(30, TimeUnit.SECONDS)) throw new IllegalStateException("release latch timed out");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
