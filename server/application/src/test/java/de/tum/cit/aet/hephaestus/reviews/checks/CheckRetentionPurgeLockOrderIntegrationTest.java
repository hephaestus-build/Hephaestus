package de.tum.cit.aet.hephaestus.reviews.checks;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Checks;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.reviews.privacy.adapter.PracticesWorkspacePurgeAdapter;
import de.tum.cit.aet.hephaestus.reviews.privacy.adapter.WorkspaceFeedbackPurgeAdapter;
import de.tum.cit.aet.hephaestus.reviews.privacy.checks.CheckRetentionService;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeapOrder;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import java.time.Duration;
import java.time.Instant;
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
 * ReviewCheck retention and a workspace purge take review locks before check locks, each in id order, so neither waits for
 * the other in a cycle. Retention writes two kinds of review: those that recorded its checks and those that cite them.
 * A hold of checks takes them in id order too.
 */
class CheckRetentionPurgeLockOrderIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private CheckRetentionService retention;

    @Autowired
    private WorkspaceFeedbackPurgeAdapter feedbackPurge;

    @Autowired
    private PracticesWorkspacePurgeAdapter purge;

    @Autowired
    private Checks holds;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Test
    void shouldFinishRetentionAndThePurgeWhenTheyRunOnTheSameWorkspaceAtOnce() throws Exception {
        var scenario = data.scenario();
        long ws = scenario.workspace().getId();
        Instant recorded = Instant.now().minus(Duration.ofDays(2));
        var created = new ArrayList<ReviewCheck>();
        for (int i = 0; i < 3; i++) created.add(data.check(scenario, CheckOutcome.MET, recorded));
        // Named by the id order of their reviews, the order in which both paths lock reviews.
        created.sort(Comparator.comparing(r -> r.getReviewId().toString()));
        ReviewCheck last = created.get(2);
        var holder = new AtomicInteger();
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            // A third transaction holds the last review, so retention stops after its other review locks.
            var blocker = threads.submit(OrganizationJobs.capture(() -> OrganizationJobs.workspace(ws)
                    .run(() -> transactions.executeWithoutResult(status -> {
                        holder.set(
                                Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                        jdbc.queryForList(
                                "SELECT id FROM review WHERE workspace_id=? AND id=? FOR UPDATE",
                                ws,
                                last.getReviewId());
                        held.countDown();
                        awaitRelease(release);
                    }))));
            assertThat(held.await(30, TimeUnit.SECONDS)).isTrue();
            Future<?> expired;
            Future<?> purged;
            try {
                expired = threads.submit(OrganizationJobs.capture(() -> purgeExpired(ws)));
                int retaining = awaitWaiter(expired, holder.get(), holder.get(), holder.get());
                // The purge starts while retention holds its other review locks. The blocker lets go only once the
                // purge waits too: if the two took reviews and checks in opposite orders, each would now wait for
                // the other.
                purged = threads.submit(OrganizationJobs.capture(() -> OrganizationJobs.workspace(ws)
                        .run(() -> transactions.executeWithoutResult(status -> {
                            feedbackPurge.deleteWorkspaceData(ws);
                            purge.deleteWorkspaceData(ws);
                        }))));
                awaitWaiter(purged, retaining, holder.get(), retaining);
            } finally {
                release.countDown();
            }
            blocker.get(30, TimeUnit.SECONDS);
            expired.get(30, TimeUnit.SECONDS);
            purged.get(30, TimeUnit.SECONDS);
        }

        for (var table : List.of("review_check", "review"))
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE workspace_id=?", Long.class, ws))
                    .as(table)
                    .isZero();
    }

    @Test
    void shouldKeepAHeldCheckUntilItsHolderCommits() {
        var scenario = data.scenario();
        long ws = scenario.workspace().getId();
        var ids = expired(scenario);

        var outcome =
                meetings.meet(Tx.stopping(() -> hold(ws, ids), "markedIncorrect"), Tx.running(() -> purgeExpired(ws)));

        assertThat(outcome.secondWaited()).isTrue();
        assertThat(outcome.first())
                .containsExactlyInAnyOrder(
                        new Checks.Held.Lapsed(NoLongerHolds.NEWER_CHECK),
                        new Checks.Held.Lapsed(NoLongerHolds.NEWER_CHECK),
                        new Checks.Held.Stands());
        assertThat(hold(ws, ids)).hasSize(3).containsOnly(new Checks.Held.Deleted());
    }

    /**
     * A third transaction holds the middle check, so retention waits with the first one, and the hold comes then. The
     * table stores the checks in the opposite order. A hold that followed it would have the last check, which retention
     * wants next, and wait for the middle one behind retention.
     */
    @Test
    void shouldFinishRetentionAndAHoldThatComesWhileItRuns() throws Exception {
        var scenario = data.scenario();
        long ws = scenario.workspace().getId();
        var ids = expired(scenario);
        HeapOrder.store("review_check", ids.reversed());
        var blocker = OrganizationJobs.workspace(ws)
                .call(() -> HeldTransaction.holdIn(
                        transactions,
                        jdbc,
                        () -> jdbc.queryForList(
                                "SELECT id FROM review_check WHERE workspace_id=? AND id=? FOR UPDATE",
                                ws,
                                ids.get(1))));

        var expiry = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(() -> purgeExpired(ws)));
        Awaitility.await().until(() -> !blocker.blockedStatements().isEmpty());
        var pid = new AtomicInteger();
        var held = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(() -> OrganizationJobs.workspace(ws)
                .call(() -> transactions.execute(status -> {
                    pid.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                    // Without an index, PostgreSQL meets the rows as the table stores them.
                    jdbc.execute("SET LOCAL enable_indexscan = off");
                    jdbc.execute("SET LOCAL enable_bitmapscan = off");
                    return hold(ws, ids);
                }))));
        blocker.commitAfter(held, () -> {
            if (held.isCompletedExceptionally()) held.join();
            Awaitility.await().until(() -> pid.get() != 0 && blocker.blocks(pid.get()));
        });

        assertThat(expiry).as("retention").succeedsWithin(Duration.ofSeconds(30));
        assertThat(held).as("the hold").succeedsWithin(Duration.ofSeconds(30));
        assertThat(held.join()).hasSize(3).containsOnly(new Checks.Held.Deleted());
    }

    /** Three checks of the same work that retention deletes, in id order. The newest replaced the other two. */
    private List<UUID> expired(ReviewIntegrationData.Scenario scenario) {
        Instant recorded = Instant.now().minus(Duration.ofDays(2));
        var ids = new ArrayList<UUID>();
        for (int i = 0; i < 3; i++)
            ids.add(data.check(scenario, CheckOutcome.MET, recorded).getId());
        ids.sort(Comparator.comparing(UUID::toString));
        return ids;
    }

    private String purgeExpired(long ws) {
        OrganizationJobs.workspace(ws)
                .run(() -> retention.purgeWorkspace(ws, Instant.now().minus(Duration.ofDays(1))));
        return "purged";
    }

    private List<Checks.Held> hold(long ws, List<UUID> ids) {
        return OrganizationJobs.workspace(ws)
                .call(() -> Objects.requireNonNull(transactions.<List<Checks.Held>>execute(
                        status -> List.copyOf(holds.hold(ws, ids).values()))));
    }

    /** Waits until a backend other than {@code except} waits for a lock that one of the two holders holds. */
    private int awaitWaiter(Future<?> waiting, int except, int holder, int otherHolder) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            var waiters = jdbc.queryForList(
                    "SELECT pid FROM pg_stat_activity WHERE pid<>? AND pg_blocking_pids(pid) && ARRAY[?,?]",
                    Integer.class,
                    except,
                    holder,
                    otherHolder);
            if (!waiters.isEmpty()) return waiters.getFirst();
            // One that ended tells its own failure here.
            if (waiting.isDone()) waiting.get();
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
