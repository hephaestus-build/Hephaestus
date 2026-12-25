package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.adapter.PracticesWorkspacePurgeAdapter;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeapOrder;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Result retention and a workspace purge take review locks before result locks, each in id order, so neither waits for
 * the other in a cycle. Retention writes two kinds of review: those that recorded its results and those that cite them.
 * A hold of results takes them in id order too.
 */
class ResultRetentionPurgeLockOrderIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ResultRetentionService retention;

    @Autowired
    private PracticesWorkspacePurgeAdapter purge;

    @Autowired
    private Results holds;

    @Autowired
    private MeetingTransactions meetings;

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

    @Test
    void shouldKeepAHeldResultUntilItsHolderCommits() {
        var scenario = data.scenario();
        long ws = scenario.workspace().getId();
        var ids = expired(scenario);

        var outcome =
                meetings.meet(Tx.stopping(() -> hold(ws, ids), "markedIncorrect"), Tx.running(() -> purgeExpired(ws)));

        assertThat(outcome.secondWaited()).isTrue();
        assertThat(outcome.first()).hasSize(3).containsOnly(new Results.Held.Ended(ResultEndReason.REPLACED));
        assertThat(hold(ws, ids)).hasSize(3).containsOnly(new Results.Held.Deleted());
    }

    /**
     * A third transaction holds the middle result, so retention waits with the first one, and the hold comes then. The
     * table stores the results in the opposite order. A hold that followed it would have the last result, which retention
     * wants next, and wait for the middle one behind retention.
     */
    @Test
    void shouldFinishRetentionAndAHoldThatComesWhileItRuns() throws Exception {
        var scenario = data.scenario();
        long ws = scenario.workspace().getId();
        var ids = expired(scenario);
        HeapOrder.store("result", ids.reversed());
        var blocker = HeldTransaction.holdIn(
                transactions, jdbc, () -> jdbc.queryForList("SELECT id FROM result WHERE id=? FOR UPDATE", ids.get(1)));

        var expiry = CompletableFuture.supplyAsync(() -> purgeExpired(ws));
        Awaitility.await().until(() -> !blocker.blockedStatements().isEmpty());
        var pid = new AtomicInteger();
        var held = CompletableFuture.supplyAsync(() -> transactions.execute(status -> {
            pid.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
            // Without an index, PostgreSQL meets the rows as the table stores them.
            jdbc.execute("SET LOCAL enable_indexscan = off");
            jdbc.execute("SET LOCAL enable_bitmapscan = off");
            return hold(ws, ids);
        }));
        Awaitility.await().until(() -> pid.get() != 0 && blocker.blocks(pid.get()));
        blocker.commitAfter(held);

        assertThat(expiry).as("retention").succeedsWithin(Duration.ofSeconds(30));
        assertThat(held).as("the hold").succeedsWithin(Duration.ofSeconds(30));
        assertThat(held.join()).hasSize(3).containsOnly(new Results.Held.Deleted());
    }

    /** Three ended results that retention deletes, in id order. */
    private List<UUID> expired(ReviewIntegrationData.Scenario scenario) {
        Instant recorded = Instant.now().minus(Duration.ofDays(2)).truncatedTo(ChronoUnit.MICROS);
        var ids = new ArrayList<UUID>();
        for (int i = 0; i < 3; i++) {
            var result = data.result(scenario, ResultOutcome.MET, recorded);
            data.end(result, recorded);
            ids.add(result.getId());
        }
        ids.sort(Comparator.comparing(UUID::toString));
        return ids;
    }

    private String purgeExpired(long ws) {
        retention.purgeWorkspace(ws, Instant.now().minus(Duration.ofDays(1)));
        return "purged";
    }

    private List<Results.Held> hold(long ws, List<UUID> ids) {
        return Objects.requireNonNull(transactions.<List<Results.Held>>execute(
                status -> List.copyOf(holds.hold(ws, ids).values())));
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
