package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import javax.sql.DataSource;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.jdbc.core.CallableStatementCreator;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.SqlTypeValue;
import org.springframework.jdbc.core.StatementCallback;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A thread that holds the copy fence asks for it again while an erasure waits for it. PostgreSQL queues a second request
 * on another connection behind the waiting erasure, which waits for the first hold: both would wait forever.
 *
 * <p>The erasure here is an exclusive request on the test's own session, with no lock bound, as the erasure runner's
 * wait has none: PostgreSQL queues it exactly as an erasure's. Each case records the backends it starts before they
 * ask. It waits for those requests only, and cleanup ends only those backends, so a regression fails within its bound
 * instead of hanging the JVM, and no other session's request is touched.
 */
class PersonDataCopyFenceSecondConnectionIntegrationTest extends BaseIntegrationTest {
    private static final String FENCE = "locktype='advisory' AND classid=2165 AND objid=1 AND objsubid=2"
            + " AND database=(SELECT oid FROM pg_database WHERE datname=current_database())";
    private static final String OWN_FENCE_ROWS =
            "SELECT count(*) FROM pg_locks WHERE " + FENCE + " AND pid=pg_backend_pid()";
    private static final String BACKEND = "SELECT pg_backend_pid()";

    @Autowired
    private PersonDataCopyFence copyFence;

    @Autowired
    private EvidenceReceipts receipts;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void shouldHoldInATransactionWhenItsThreadHoldsALeaseAndAnErasureWaits() throws Exception {
        // The shape of the public feedback history read and of a work place composition.
        assertAskingAgainFinishes((ours, erasureWaits) -> {
            try (var lease = copyFence.capture()) {
                ours.add(backend(lease.jdbc()));
                erasureWaits.run();
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    ours.add(backend(jdbc));
                    receipts.holdCopyAdmission();
                    assertThat(copyFence.heldForCapture()).isTrue();
                    assertThat(count(jdbc))
                            .as("the transaction relies on its thread's lease and asks for nothing")
                            .isZero();
                });
                lease.jdbc().queryForObject("SELECT 1", Integer.class);
            }
        });
    }

    @Test
    void shouldServeALeaseInItsThreadsTransactionWhenAnErasureWaits() throws Exception {
        // The shape of a result stage: its transaction holds the fence, then the admission policy reads custody. The
        // erasure waits for that transaction, so the read runs in the transaction itself, and the erasure goes next.
        assertAskingAgainFinishes((ours, erasureWaits) -> new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> {
                    ours.add(backend(jdbc));
                    receipts.holdCopyAdmission();
                    erasureWaits.run();
                    assertThat(receipts.custody(1L, List.of(UUID.randomUUID()), null))
                            .isNotNull();
                }));
    }

    @Test
    void shouldAnswerALeaseServedInATransactionOnlyOnItsThreadWhileTheTransactionRuns() throws Exception {
        var served = new PersonDataCopyFence.Lease[1];
        assertAskingAgainFinishes((ours, erasureWaits) -> {
            ExecutorService other = Executors.newVirtualThreadPerTaskExecutor();
            try {
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    int transaction = backend(jdbc);
                    ours.add(transaction);
                    receipts.holdCopyAdmission();
                    erasureWaits.run();
                    served[0] = copyFence.capture();
                    assertThat(backend(served[0].jdbc()))
                            .as("its statements run in the transaction that holds the fence")
                            .isEqualTo(transaction);
                    var lease = Objects.requireNonNull(served[0]);
                    var elsewhere = other.submit(() -> lease.jdbc().queryForObject("SELECT 1", Integer.class));
                    assertThatThrownBy(() -> elsewhere.get(15, TimeUnit.SECONDS))
                            .as("another thread cannot use it")
                            .hasCauseInstanceOf(IllegalStateException.class);
                    assertThatThrownBy(lease::detach)
                            .as("nothing may keep it past the transaction")
                            .isInstanceOf(IllegalStateException.class);
                    // A callback that receives the connection or a statement could keep it past the transaction.
                    assertThatThrownBy(() -> lease.jdbc().execute((ConnectionCallback<Object>) connection -> 1))
                            .isInstanceOf(UnsupportedOperationException.class);
                    assertThatThrownBy(() -> lease.jdbc().execute((StatementCallback<Object>) statement -> 1))
                            .isInstanceOf(UnsupportedOperationException.class);
                    assertThatThrownBy(() -> lease.jdbc()
                                    .query(
                                            (PreparedStatementCreator)
                                                    connection -> connection.prepareStatement("SELECT 1"),
                                            (rs, row) -> 1))
                            .isInstanceOf(UnsupportedOperationException.class);
                    assertThatThrownBy(() -> lease.jdbc()
                                    .call(
                                            (CallableStatementCreator) connection -> connection.prepareCall("SELECT 1"),
                                            List.of()))
                            .isInstanceOf(UnsupportedOperationException.class);
                    // A bound value that sets itself receives the statement, through an otherwise allowed overload.
                    SqlTypeValue handle = (statement, index, sqlType, typeName) -> statement.setInt(index, 1);
                    assertThatThrownBy(() -> lease.jdbc().queryForObject("SELECT ?::int", Integer.class, handle))
                            .isInstanceOf(UnsupportedOperationException.class);
                    assertThatThrownBy(() ->
                                    lease.jdbc().update("SELECT ?::int", new SqlParameterValue(Types.INTEGER, handle)))
                            .isInstanceOf(UnsupportedOperationException.class);
                    assertThat(lease.jdbc()
                                    .queryForObject(
                                            "SELECT cardinality(?::int[])",
                                            Integer.class,
                                            new SqlArrayValue("int", 1, 2)))
                            .as("Spring's array binding, which the custody reads use, stays allowed")
                            .isEqualTo(2);
                });
            } finally {
                other.shutdownNow();
            }
            var lease = Objects.requireNonNull(served[0]);
            assertThatThrownBy(() -> lease.jdbc().queryForObject("SELECT 1", Integer.class))
                    .as("it reads nothing once the transaction has ended")
                    .isInstanceOf(IllegalStateException.class);
            lease.close();
        });
    }

    @Test
    void shouldNestALeaseWhenItsThreadHoldsALeaseAndAnErasureWaits() throws Exception {
        // The shape of a late read whose history read checks custody inside the read's lease.
        assertAskingAgainFinishes((ours, erasureWaits) -> {
            try (var lease = copyFence.capture()) {
                ours.add(backend(lease.jdbc()));
                erasureWaits.run();
                assertThat(receipts.custody(1L, List.of(UUID.randomUUID()), null))
                        .isNotNull();
                lease.jdbc().queryForObject("SELECT 1", Integer.class);
            }
        });
    }

    @Test
    void shouldGiveALeaseItsOwnLockWhenItsThreadsTransactionHoldsTheFence() throws SQLException {
        var transactions = new TransactionTemplate(transactionManager);
        var lease = Objects.requireNonNull(transactions.execute(status -> {
            receipts.holdCopyAdmission();
            return copyFence.capture();
        }));
        try {
            assertThat(count(lease.jdbc()))
                    .as("the lease locks the fence on its own session, so it may outlive the transaction")
                    .isEqualTo(1);
            assertThat(erasureCouldStart())
                    .as("the lease still holds the fence after the commit")
                    .isFalse();
        } finally {
            lease.close();
        }
        assertThat(erasureCouldStart()).isTrue();
    }

    @Test
    void shouldKeepALeaseLockedUntilTheTransactionThatReliesOnItEnds() throws Exception {
        // An evidence copy may close the last lease on another thread while a transaction of the lease's thread
        // relies on it.
        var transactions = new TransactionTemplate(transactionManager);
        ExecutorService other = Executors.newVirtualThreadPerTaskExecutor();
        try {
            var lease = copyFence.capture();
            transactions.executeWithoutResult(status -> {
                receipts.holdCopyAdmission();
                try {
                    other.submit(lease::close).get(15, TimeUnit.SECONDS);
                    assertThat(erasureCouldStart())
                            .as("the closed lease keeps its lock while this transaction relies on it")
                            .isFalse();
                } catch (Exception failed) {
                    throw new IllegalStateException(failed);
                }
            });
        } finally {
            other.shutdownNow();
        }
        assertThat(erasureCouldStart())
                .as("the lock ends with the last transaction that relied on it")
                .isTrue();
    }

    @Test
    void shouldLockAgainOnceTheHoldingTransactionCompletes() {
        // PostgreSQL releases the transaction's lock at commit, before Spring runs the after-commit callbacks.
        var leaseRows = new AtomicInteger(-1);
        var nestedRows = new AtomicInteger(-1);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            copyFence.holdForCapture();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try (var lease = copyFence.capture()) {
                        leaseRows.set(count(lease.jdbc()));
                    }
                    var requiresNew = new TransactionTemplate(transactionManager);
                    requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                    requiresNew.executeWithoutResult(inner -> {
                        copyFence.holdForCapture();
                        nestedRows.set(count(jdbc));
                    });
                }
            });
        });
        assertThat(leaseRows.get())
                .as("a lease after the commit takes its own lock")
                .isEqualTo(1);
        assertThat(nestedRows.get())
                .as("a transaction after the commit takes its own lock")
                .isEqualTo(1);
    }

    @Test
    void shouldRefuseACopyHoldOrLeaseThatStartsWhileItsTransactionCompletes() {
        var refusals = new AtomicInteger();
        // A refused hold marks its transaction for rollback, so the commit fails closed as well.
        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    copyFence.holdForCapture();
                    // Spring logs and drops an exception thrown here, so the callback counts the refusals.
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override
                        public void beforeCompletion() {
                            try {
                                copyFence.holdForCapture();
                            } catch (IllegalStateException refused) {
                                refusals.incrementAndGet();
                            }
                            try (var lease = copyFence.capture()) {
                                lease.jdbc().queryForObject("SELECT 1", Integer.class);
                            } catch (IllegalStateException refused) {
                                refusals.incrementAndGet();
                            }
                        }
                    });
                }))
                .isInstanceOf(UnexpectedRollbackException.class);
        assertThat(refusals.get())
                .as("a hold and a lease asked after the transaction's hold started to complete")
                .isEqualTo(2);
    }

    @Test
    void shouldEndAHoldTakenDuringCompletionBeforeAnyAfterCommitCallback() {
        // No hold of the transaction has ended yet, so this first one is taken; it must not outlive the commit. The
        // callback ties with the fence's own order and was registered first, so its afterCommit runs first.
        var nestedRows = new AtomicInteger(-1);
        var lateHold = new AtomicBoolean();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public int getOrder() {
                    return Ordered.HIGHEST_PRECEDENCE;
                }

                @Override
                public void beforeCompletion() {
                    copyFence.holdForCapture();
                    lateHold.set(count(jdbc) == 1);
                }

                @Override
                public void afterCommit() {
                    var requiresNew = new TransactionTemplate(transactionManager);
                    requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                    requiresNew.executeWithoutResult(inner -> {
                        copyFence.holdForCapture();
                        nestedRows.set(count(jdbc));
                    });
                }
            });
        });
        assertThat(lateHold)
                .as("the hold taken during completion holds the lock until the commit")
                .isTrue();
        assertThat(nestedRows.get())
                .as("a transaction after the commit takes its own lock")
                .isEqualTo(1);
    }

    @Test
    void shouldRefuseToWaitForItsOwnThreadWhenTheModesDiffer() throws Exception {
        Set<Integer> ours = ConcurrentHashMap.newKeySet();
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        Future<?> refused = executor.submit(() -> {
            var transactions = new TransactionTemplate(transactionManager);
            try (var lease = copyFence.capture()) {
                ours.add(backend(lease.jdbc()));
                assertThatThrownBy(copyFence::erase).isInstanceOf(IllegalStateException.class);
                assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
                            ours.add(backend(jdbc));
                            copyFence.holdForErasure();
                        }))
                        .isInstanceOf(IllegalStateException.class);
            }
            try (var erasure = copyFence.erase()) {
                ours.add(backend(erasure.jdbc()));
                assertThatThrownBy(copyFence::capture).isInstanceOf(IllegalStateException.class);
                assertThatThrownBy(() -> transactions.executeWithoutResult(status -> copyFence.holdForCapture()))
                        .isInstanceOf(IllegalStateException.class);
                transactions.executeWithoutResult(status -> {
                    assertThat(copyFence.tryHoldForCapture())
                            .as("a capture's try answers that an erasure holds the fence, as from another thread")
                            .isFalse();
                    assertThat(copyFence.heldForCapture()).isFalse();
                });
            }
            return null;
        });
        try {
            // Before the fix, each blocking request waited for its own thread's hold forever.
            finish(refused, "a request under its own thread's hold of the other mode");
        } finally {
            release(executor, refused, ours, 20);
        }
        assertThat(rowsOf(ours)).as("no request of this case is left").isZero();
    }

    @Test
    void shouldGrantTheOtherModeInTheTransactionThatHoldsTheFence() {
        // The transaction's own backend holds the lock, and PostgreSQL grants it the other mode at once, as before.
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            copyFence.holdForErasure();
            copyFence.holdForCapture();
            assertThat(copyFence.tryHoldForCapture()).isTrue();
            assertThat(copyFence.heldForCapture()).isTrue();
        });
    }

    @Test
    void shouldWaitForADetachedLeaseOfTheOtherModeAsForAnotherThreads() throws Exception {
        // An evidence spool detaches its lease when its scope ends while copies keep it; another thread removes them.
        Set<Integer> ours = ConcurrentHashMap.newKeySet();
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        var detached = new CompletableFuture<PersonDataCopyFence.Lease>();
        Future<?> erasing = executor.submit(() -> {
            var lease = copyFence.capture();
            ours.add(backend(lease.jdbc()));
            lease.detach();
            detached.complete(lease);
            try (var erasure = copyFence.erase()) {
                erasure.jdbc().queryForObject("SELECT 1", Integer.class);
            }
            return null;
        });
        try {
            var lease = detached.get(15, TimeUnit.SECONDS);
            // The erasure's own session is the fence's; it is the one exclusive request that the detached lease blocks.
            Awaitility.await()
                    .atMost(15, TimeUnit.SECONDS)
                    .until(() -> Objects.requireNonNull(jdbc.queryForObject(
                                    "SELECT count(*) FROM pg_locks WHERE " + FENCE
                                            + " AND mode='ExclusiveLock' AND NOT granted AND pg_blocking_pids(pid) && ?::int[]",
                                    Integer.class,
                                    (Object) ours.toArray(Integer[]::new)))
                            > 0);
            assertThat(erasing).as("the erasure waits for the detached lease").isNotDone();
            executor.submit(lease::close).get(15, TimeUnit.SECONDS);
            finish(erasing, "an erasure after the detached lease closed");
        } finally {
            release(executor, erasing, ours, 20);
        }
        assertThat(rowsOf(ours)).as("no request of this case is left").isZero();
    }

    /**
     * {@code asking} holds the fence, records its backends in the given set, and calls the given step, which returns
     * once an erasure waits for that hold. Then it asks again. It must finish, and the erasure after it.
     */
    private void assertAskingAgainFinishes(BiConsumer<Set<Integer>, Runnable> asking) throws Exception {
        Set<Integer> ours = ConcurrentHashMap.newKeySet();
        var held = new CountDownLatch(1);
        var erasureWaits = new CountDownLatch(1);
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        Future<?> reader = executor.submit(() -> asking.accept(ours, () -> {
            held.countDown();
            try {
                assertThat(erasureWaits.await(20, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        }));
        Future<?> erasure = null;
        try {
            assertThat(held.await(15, TimeUnit.SECONDS)).isTrue();
            var erasureBackend = new CompletableFuture<Integer>();
            erasure = executor.submit(() -> erase(ours, erasureBackend));
            awaitWaiting(erasureBackend.get(15, TimeUnit.SECONDS));
            erasureWaits.countDown();
            // Before the fix, the second request queued behind the erasure and never ended.
            finish(reader, "a second request of the thread that holds the fence");
            finish(erasure, "the erasure after the thread's hold ended");
        } finally {
            erasureWaits.countDown();
            release(executor, reader, ours, 20);
            if (erasure != null) release(executor, erasure, ours, 60);
        }
        assertThat(rowsOf(ours)).as("no request of this case is left").isZero();
    }

    /**
     * An erasure's exclusive wait on the test's own session, with no lock bound. Its backend is recorded before it
     * asks. A session in an unknown lock state is never returned to the pool.
     */
    private Void erase(Set<Integer> ours, CompletableFuture<Integer> backend) throws SQLException {
        try (var connection = dataSource.getConnection()) {
            try (Statement statement = connection.createStatement()) {
                try (var result = statement.executeQuery(BACKEND)) {
                    result.next();
                    int pid = result.getInt(1);
                    ours.add(pid);
                    backend.complete(pid);
                }
                statement.execute("SET lock_timeout = 0");
                statement.execute("SELECT pg_advisory_lock(2165,1)");
                statement.execute("SELECT pg_advisory_unlock(2165,1)");
                statement.execute("RESET lock_timeout");
            } catch (SQLException | RuntimeException failed) {
                connection.abort(Runnable::run);
                throw failed;
            }
        }
        return null;
    }

    private void awaitWaiting(int erasureBackend) {
        Awaitility.await()
                .atMost(15, TimeUnit.SECONDS)
                .until(() -> Objects.requireNonNull(jdbc.queryForObject(
                                "SELECT count(*) FROM pg_locks WHERE " + FENCE
                                        + " AND mode='ExclusiveLock' AND NOT granted AND pid=?",
                                Integer.class,
                                erasureBackend))
                        > 0);
    }

    private static int count(JdbcOperations session) {
        return Objects.requireNonNull(session.queryForObject(OWN_FENCE_ROWS, Integer.class));
    }

    private static int backend(JdbcOperations session) {
        return Objects.requireNonNull(session.queryForObject(BACKEND, Integer.class));
    }

    /** Whether an erasure on another session could take the fence now; it releases it again at once. */
    private boolean erasureCouldStart() throws SQLException {
        try (var connection = dataSource.getConnection();
                var statement = connection.prepareStatement(
                        // CASE fixes the order: the unlock runs only after a granted try.
                        "SELECT CASE WHEN pg_try_advisory_lock(2165,1) THEN pg_advisory_unlock(2165,1) ELSE false END");
                var result = statement.executeQuery()) {
            return result.next() && result.getBoolean(1);
        }
    }

    private int rowsOf(Set<Integer> ours) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM pg_locks WHERE " + FENCE + " AND pid = ANY(?::int[])", Integer.class, (Object)
                        ours.toArray(Integer[]::new)));
    }

    /**
     * Waits for {@code future}. Each second until it ends, it ends this case's own backends that still hold or wait for
     * the fence, which frees whatever of the case waits behind them. It never joins a thread that still waits, so a
     * failed cleanup cannot hang the JVM.
     */
    private void release(ExecutorService executor, Future<?> future, Set<Integer> ours, int seconds)
            throws InterruptedException {
        try {
            for (int waited = 0; waited < seconds && !future.isDone(); waited++) {
                try {
                    future.get(1, TimeUnit.SECONDS);
                } catch (ExecutionException | TimeoutException ended) {
                    // Ended with the case's own failure, or still waits.
                }
                if (future.isDone()) break;
                jdbc.queryForList(
                                "SELECT DISTINCT pid FROM pg_locks WHERE " + FENCE + " AND pid = ANY(?::int[])",
                                Integer.class,
                                (Object) ours.toArray(Integer[]::new))
                        .forEach(pid -> jdbc.queryForObject("SELECT pg_terminate_backend(?)", Boolean.class, pid));
            }
            if (!future.isDone()) throw new AssertionError("cleanup did not finish in " + seconds + " s");
        } finally {
            if (future.isDone()) executor.shutdown();
            else executor.shutdownNow();
        }
    }

    private static void finish(Future<?> future, String what) throws Exception {
        try {
            future.get(15, TimeUnit.SECONDS);
        } catch (TimeoutException stuck) {
            throw new AssertionError(what + " still waits: requests behind a waiting erasure never end", stuck);
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof Exception cause) throw cause;
            throw failed;
        }
    }
}
