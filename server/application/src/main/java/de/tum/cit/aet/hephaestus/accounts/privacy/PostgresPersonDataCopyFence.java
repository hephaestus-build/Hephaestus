package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.springframework.core.Ordered;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.CallableStatementCallback;
import org.springframework.jdbc.core.CallableStatementCreator;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ParameterizedPreparedStatementSetter;
import org.springframework.jdbc.core.PreparedStatementCallback;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.PreparedStatementSetter;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.SqlTypeValue;
import org.springframework.jdbc.core.StatementCallback;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.jdbc.support.SqlValue;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Session locks cover file IO without keeping a content transaction open. Every pooled connection is
 * unlocked before it is returned. The two-integer key space is separate from the native identity locks.
 * https://www.postgresql.org/docs/current/explicit-locking.html#ADVISORY-LOCKS
 *
 * <p>It admits captures across runtimes only. Each content reader keeps its own workspace predicates.
 *
 * <p>A thread that holds the fence never waits for it again on another connection. PostgreSQL queues that second
 * request behind a waiting erasure, and the erasure waits for the first hold, which waits for its own thread: no
 * deadlock is detected, and both waits are unbounded. So:
 *
 * <ul>
 *   <li>Under a lease, a nested lease shares the lease's session, and a transaction hold takes no lock. The session
 *       stays locked until its last lease and the last transaction that relied on it have ended, whichever thread
 *       closes the lease.
 *   <li>Under a transaction hold, a nested transaction hold takes no lock, until the holding transaction starts to
 *       complete. A lease takes its own lock without waiting, and may then outlive the transaction. While an erasure
 *       waits for this transaction, it cannot get one: its statements then run in the transaction itself, so they run
 *       only while the transaction holds the lock. Such a lease answers only on its own thread, and only until the
 *       transaction starts to complete.
 *   <li>A request in the other mode would wait for its own thread: it fails at once, and a capture's try answers that
 *       an erasure holds the fence. Two exceptions wait as before: a request in the transaction that holds the other
 *       mode, whose own backend PostgreSQL grants at once, and a request under a lease that its scope detached
 *       ({@link Lease#detach()}), which another thread may close.
 * </ul>
 *
 * <p>A transaction hold is tracked until its transaction completes. Before it stands in for another request, the fence
 * checks in PostgreSQL that its backend still holds the lock. No caller uses {@code NESTED} propagation or savepoints
 * with this fence.
 */
@Component
public class PostgresPersonDataCopyFence implements PersonDataCopyFence {
    /** Callbacks that receive the connection or a statement, which could keep it past the transaction's hold. */
    @SuppressWarnings("deprecation") // The deprecated setter type still hands its statement to the caller's code.
    private static final List<Class<?>> STATEMENT_HANDLES = List.of(
            ConnectionCallback.class,
            StatementCallback.class,
            PreparedStatementCreator.class,
            CallableStatementCreator.class,
            PreparedStatementCallback.class,
            CallableStatementCallback.class,
            PreparedStatementSetter.class,
            BatchPreparedStatementSetter.class,
            ParameterizedPreparedStatementSetter.class);

    private static final int NO_BACKEND = -1;

    private final DataSource dataSource;
    private final JdbcTemplate jdbc;
    /**
     * Per instance: a test that runs two servers in one JVM gives each its own fence, and one thread may use both. A
     * static field would let one server's hold stand in for the other's. The application has one instance.
     */
    @SuppressWarnings("ThreadLocalUsage") // one per fence on purpose, see above
    private final ThreadLocal<Holder> held = new ThreadLocal<>();

    public PostgresPersonDataCopyFence(DataSource dataSource, JdbcTemplate jdbc) {
        this.dataSource = dataSource;
        this.jdbc = jdbc;
    }

    @Override
    public Lease capture() {
        return lease(false);
    }

    @Override
    public Lease erase() {
        return lease(true);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdForCapture() {
        requireNotCompleting();
        requireReadCommitted();
        if (reuse(false)) return;
        waitUnbounded("SELECT pg_advisory_xact_lock_shared(2165,1)");
        holdUntilCompletion(false);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean tryHoldForCapture() {
        requireNotCompleting();
        // The answer the database would give: this thread's erasure holds the fence.
        if (erasingHere()) return false;
        if (current() != null) {
            requireReadCommitted();
            if (reuse(false)) return true;
        }
        Boolean acquired = jdbc.queryForObject("""
                SELECT CASE WHEN current_setting('transaction_isolation')='read committed'
                    THEN pg_try_advisory_xact_lock_shared(2165,1) END
                """, Boolean.class);
        if (acquired == null) throw new IllegalStateException("Copy admission requires a READ_COMMITTED transaction");
        if (!acquired) return false;
        holdUntilCompletion(false);
        return true;
    }

    /**
     * Also registers the current transaction as relying on this thread's hold, as a hold would, so the hold that it
     * reports outlives the transaction.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean heldForCapture() {
        if (!erasingHere() && reuse(false)) return true;
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM pg_locks WHERE locktype='advisory' AND classid=2165 AND objid=1
                  AND objsubid=2 AND pid=pg_backend_pid() AND granted)
                """, Boolean.class));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdForErasure() {
        requireNotCompleting();
        if (reuse(true)) return;
        waitUnbounded("SELECT pg_advisory_xact_lock(2165,1)");
        holdUntilCompletion(true);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdForErasureInRequest() {
        requireNotCompleting();
        if (reuse(true)) return;
        // Queue an exclusive request so later captures cannot starve an erasure.
        // Two people can delete their accounts at the same time: the second one waits here for the first erasure.
        // If only captures hold the fence, the wait stays short, because no new capture starts while this request
        // waits.
        jdbc.queryForObject("""
                SELECT set_config('lock_timeout', CASE WHEN EXISTS (SELECT 1 FROM pg_locks l
                  JOIN pg_database d ON d.oid=l.database AND d.datname=current_database()
                  WHERE l.locktype='advisory' AND l.classid=2165 AND l.objid=1 AND l.objsubid=2
                    AND l.mode='ExclusiveLock' AND l.granted) THEN '30s' ELSE '2s' END, true)
                """, String.class);
        try {
            jdbc.query("SELECT pg_advisory_xact_lock(2165,1)", rs -> {});
        } catch (UncategorizedSQLException failure) {
            // PostgreSQL reports lock_timeout as lock_not_available. Spring's default translator may leave it raw.
            if (failure.getCause() instanceof SQLException cause && "55P03".equals(cause.getSQLState())) {
                throw new CannotAcquireLockException("The person data copy fence is busy", failure);
            }
            throw failure;
        }
        jdbc.execute("SET LOCAL lock_timeout TO DEFAULT");
        holdUntilCompletion(true);
    }

    /**
     * A hold of the current transaction has started to complete and still holds the lock: a new hold now would stand in
     * for work after the commit, and a lease would queue behind an erasure that waits for this transaction.
     */
    private static void requireNotCompleting() {
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.getSynchronizations().stream()
                        .anyMatch(synchronization ->
                                synchronization instanceof Completion completion && completion.completing()))
            throw new IllegalStateException("Copy admission cannot start while its transaction completes");
    }

    private void requireReadCommitted() {
        if (!"read committed"
                .equals(jdbc.queryForObject("SELECT current_setting('transaction_isolation')", String.class)))
            throw new IllegalStateException("Copy admission requires a READ_COMMITTED transaction");
    }

    /**
     * Copies and erasures wait for each other however long the other side runs, not for the pool's lock bound. Only
     * this wait: {@code DEFAULT} is the session's value, so the rest of the transaction keeps the bound.
     */
    private void waitUnbounded(String lock) {
        jdbc.execute("SET LOCAL lock_timeout = 0");
        jdbc.query(lock, rs -> {});
        jdbc.execute("SET LOCAL lock_timeout TO DEFAULT");
    }

    /**
     * The innermost hold of this thread that still holds its lock. A transaction hold is checked in PostgreSQL: one taken
     * while another synchronization completes the transaction misses this fence's {@code beforeCompletion}, and a
     * callback that Spring orders before this fence's {@code afterCommit} could otherwise rely on it after PostgreSQL
     * released the lock at commit.
     */
    private @Nullable Holder standing() {
        Holder holder = current();
        while (holder != null && holder.session == null && !locked(holder)) {
            holder.end();
            holder = current();
        }
        return holder;
    }

    /** Whether the backend of a transaction hold still holds its lock. */
    private boolean locked(Holder holder) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                """
                SELECT EXISTS(SELECT 1 FROM pg_locks WHERE locktype='advisory' AND classid=2165 AND objid=1
                  AND objsubid=2 AND pid=? AND mode=? AND granted)
                """, Boolean.class, holder.backend, holder.exclusive ? "ExclusiveLock" : "ShareLock"));
    }

    /** The innermost hold of this thread that still stands; ended ones are dropped. */
    private @Nullable Holder current() {
        Holder holder = held.get();
        while (holder != null && holder.ended()) holder = holder.outer;
        if (holder == null) held.remove();
        else held.set(holder);
        return holder;
    }

    /**
     * Whether this thread holds the fence for an erasure that no capture of the thread can share: not the current
     * transaction's own hold, whose backend PostgreSQL grants a capture at once.
     */
    private boolean erasingHere() {
        Holder holder = standing();
        return holder != null
                && holder.exclusive
                && !holder.detached()
                && !holder.heldBy(TransactionSynchronizationManager.getSynchronizations());
    }

    /**
     * Whether this thread already holds the fence in this mode. The current transaction then relies on that hold
     * until it completes, unless it is the transaction that holds it.
     */
    private boolean reuse(boolean exclusive) {
        Holder holder = standing();
        if (holder == null) return false;
        var synchronizations = TransactionSynchronizationManager.getSynchronizations();
        // In the transaction that holds the other mode, the request goes to its own backend, which holds the lock.
        if (holder.exclusive != exclusive && (holder.detached() || holder.heldBy(synchronizations))) return false;
        holder.require(exclusive);
        if (holder.heldBy(synchronizations)) return true;
        Object transaction = new Object();
        if (!holder.rely(transaction)) return false;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                holder.done(transaction);
            }
        });
        return true;
    }

    /**
     * The current transaction took the lock. It stops standing in for other requests before it commits or rolls back:
     * PostgreSQL releases the lock at the end of the transaction, before Spring runs its after-commit callbacks.
     */
    private void holdUntilCompletion(boolean exclusive) {
        int backend = Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
        var holder = new Holder(exclusive, null, current(), backend);
        var completion = new Completion(holder);
        holder.transaction = completion;
        TransactionSynchronizationManager.registerSynchronization(completion);
        held.set(holder);
    }

    private Lease lease(boolean exclusive) {
        requireNotCompleting();
        Holder holder = standing();
        // A detached lease of the other mode is waited for, as another thread's would be.
        if (holder != null && holder.exclusive != exclusive && holder.detached()) holder = null;
        if (holder != null) {
            holder.require(exclusive);
            Session session = holder.session;
            if (session != null) {
                if (holder.open()) return lease(session.jdbc, holder::close, holder::detach);
                // Another thread closed its last lease meanwhile: ask again.
                return lease(exclusive);
            } else {
                // The thread's transaction holds the fence. A session that locks it on its own may outlive the
                // transaction; waiting for that lock would queue behind an erasure that waits for the transaction.
                Session own = open(exclusive ? "pg_try_advisory_lock" : "pg_try_advisory_lock_shared");
                if (own != null) {
                    var nested = new Holder(exclusive, own, holder, NO_BACKEND);
                    held.set(nested);
                    return lease(own.jdbc, nested::close, nested::detach);
                }
                // An erasure waits for this transaction: its statements run in the transaction, under its hold.
                return lease(inTransaction(holder), () -> {}, () -> {
                    throw new IllegalStateException("A copy cannot outlive the transaction whose hold it uses");
                });
            }
        }
        // A waiting lock always answers granted.
        Session session = Objects.requireNonNull(open(exclusive ? "pg_advisory_lock" : "pg_advisory_lock_shared"));
        var outer = new Holder(exclusive, session, null, NO_BACKEND);
        held.set(outer);
        return lease(session.jdbc, outer::close, outer::detach);
    }

    /**
     * The transaction's own statements, as a lease's: each runs in the holding transaction, so only while it holds the
     * lock, and a server-ended transaction fails them. They answer only on this thread, while the holding transaction is
     * the current one and has not started to complete. A lazy stream could be read later, so it is refused.
     */
    private JdbcOperations inTransaction(Holder transaction) {
        Thread owner = Thread.currentThread();
        InvocationHandler guard = (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) return method.invoke(jdbc, args);
            if (Thread.currentThread() != owner
                    || transaction.ended()
                    || !TransactionSynchronizationManager.isSynchronizationActive()
                    || !transaction.heldBy(TransactionSynchronizationManager.getSynchronizations())
                    || !locked(transaction))
                throw new IllegalStateException("This copy read outlived the transaction whose hold it used");
            for (Class<?> parameter : method.getParameterTypes())
                if (STATEMENT_HANDLES.stream().anyMatch(handle -> handle.isAssignableFrom(parameter)))
                    throw new UnsupportedOperationException(
                            "A copy read under a transaction's hold hands out no connection or statement");
            if (args != null) for (Object argument : args) requireNoStatementHandle(argument);
            if (method.getName().startsWith("queryForStream"))
                throw new UnsupportedOperationException(
                        "A copy read under a transaction's hold returns no lazy stream");
            try {
                return method.invoke(jdbc, args);
            } catch (InvocationTargetException failure) {
                throw Objects.requireNonNull(failure.getCause());
            }
        };
        return (JdbcOperations) Proxy.newProxyInstance(
                JdbcOperations.class.getClassLoader(), new Class<?>[] {JdbcOperations.class}, guard);
    }

    /**
     * A bound value that sets itself receives the live statement, also inside a {@link SqlParameterValue} or an argument
     * array. Spring's own {@link SqlArrayValue}, which the custody reads bind, keeps nothing.
     */
    private static void requireNoStatementHandle(@Nullable Object value) {
        if (value instanceof SqlParameterValue wrapped) {
            requireNoStatementHandle(wrapped.getValue());
        } else if (value instanceof Object[] values) {
            for (Object element : values) requireNoStatementHandle(element);
        } else if (value instanceof Iterable<?> values) {
            for (Object element : values) requireNoStatementHandle(element);
        } else if ((value instanceof SqlValue || value instanceof SqlTypeValue)
                && value.getClass() != SqlArrayValue.class) {
            throw new UnsupportedOperationException(
                    "A copy read under a transaction's hold binds no value that receives the statement");
        }
    }

    private static Lease lease(JdbcOperations receipts, Runnable release, Runnable detach) {
        return new Lease() {
            // One close releases.
            private final AtomicBoolean closed = new AtomicBoolean();

            @Override
            public JdbcOperations jdbc() {
                return receipts;
            }

            @Override
            public void close() {
                if (closed.compareAndSet(false, true)) release.run();
            }

            @Override
            public void detach() {
                detach.run();
            }
        };
    }

    /**
     * Ends a transaction's hold. It runs before every synchronization of a later order. One that ties with it may run its
     * after-commit callback first, so a hold that is relied on is also checked in PostgreSQL ({@code standing()}).
     */
    private static final class Completion implements TransactionSynchronization {
        private final Holder holder;
        private volatile boolean completing;

        private Completion(Holder holder) {
            this.holder = holder;
        }

        boolean completing() {
            return completing;
        }

        @Override
        public int getOrder() {
            return Ordered.HIGHEST_PRECEDENCE;
        }

        @Override
        public void beforeCompletion() {
            completing = true;
            holder.end();
        }

        @Override
        public void afterCommit() {
            completing = false;
            holder.end();
        }

        @Override
        public void afterCompletion(int status) {
            completing = false;
            holder.end();
        }
    }

    /**
     * What one thread holds of the fence: a lease's session, or its transaction's lock, inside {@code outer}. Another
     * thread may close a lease (an evidence copy keeps it until its last file is removed), so the counts are guarded.
     */
    private final class Holder {
        private final boolean exclusive;
        private final @Nullable Session session;
        private final @Nullable Holder outer;
        /** The backend whose transaction holds the lock, or {@link #NO_BACKEND} for a lease's session. */
        private final int backend;

        private @Nullable TransactionSynchronization transaction;
        private final Set<Object> relying = new HashSet<>();
        private int leases;
        private boolean ended;
        private boolean detached;

        private Holder(boolean exclusive, @Nullable Session session, @Nullable Holder outer, int backend) {
            this.exclusive = exclusive;
            this.session = session;
            this.outer = outer;
            this.backend = backend;
            this.leases = session == null ? 0 : 1;
        }

        /** A request in the other mode would wait for its own thread forever. */
        void require(boolean exclusive) {
            if (exclusive != this.exclusive)
                throw new IllegalStateException(
                        exclusive
                                ? "An erasure cannot wait for its own thread's copy admission"
                                : "A copy cannot wait for its own thread's erasure");
        }

        boolean heldBy(List<TransactionSynchronization> current) {
            return transaction != null && current.contains(transaction);
        }

        synchronized boolean ended() {
            return ended;
        }

        synchronized boolean detached() {
            return detached;
        }

        /** The creating thread's scope ended while its session stays open for something another thread closes. */
        void detach() {
            synchronized (this) {
                detached = true;
            }
        }

        synchronized boolean open() {
            if (ended) return false;
            leases++;
            return true;
        }

        synchronized boolean rely(Object dependent) {
            if (ended) return false;
            relying.add(dependent);
            return true;
        }

        /** A transaction that relied on this hold completed; it may have been the last thing that kept the session. */
        void done(Object dependent) {
            synchronized (this) {
                relying.remove(dependent);
                if (session == null || leases > 0 || !relying.isEmpty() || ended) return;
                ended = true;
            }
            unlock();
        }

        /** A lease of this holder closes. The session unlocks once no lease and no relying transaction is left. */
        void close() {
            synchronized (this) {
                if (--leases > 0 || !relying.isEmpty() || ended) return;
                ended = true;
            }
            unlock();
        }

        /** The holding transaction starts to complete: from now on, its lock stands in for nothing. */
        void end() {
            synchronized (this) {
                ended = true;
            }
            if (held.get() == this) current();
        }

        private void unlock() {
            if (held.get() == this) current();
            Objects.requireNonNull(session).close(exclusive ? "pg_advisory_unlock" : "pg_advisory_unlock_shared");
        }
    }

    /**
     * A dedicated pooled connection with no lock bound, holding the advisory lock that {@code lock} takes, or none for
     * null. A {@code pg_try_*} lock that is not granted closes the connection and answers null.
     */
    private @Nullable Session open(@Nullable String lock) {
        Connection connection;
        try {
            connection = dataSource.getConnection();
        } catch (SQLException exception) {
            throw new IllegalStateException("Copy admission is unavailable", exception);
        }
        boolean granted;
        try {
            connection.setAutoCommit(true);
            // The lease, and its receipt writes, wait for the other side to finish, not for the pool's lock bound;
            // close() restores the bound.
            try (var unbounded = connection.createStatement()) {
                unbounded.execute("SET lock_timeout = 0");
            }
            granted = lock == null || execute(connection, lock);
        } catch (SQLException exception) {
            // The session may have no lock bound now: never return it to the pool.
            try {
                connection.abort(Runnable::run);
            } catch (SQLException abortFailure) {
                exception.addSuppressed(abortFailure);
            }
            try {
                connection.close();
            } catch (SQLException closeFailure) {
                exception.addSuppressed(closeFailure);
            }
            throw new IllegalStateException("Copy admission is unavailable", exception);
        }
        var session = new Session(connection);
        if (granted) return session;
        session.close(null);
        return null;
    }

    private static final class Session {
        private final Connection connection;
        private final JdbcTemplate jdbc;

        private Session(Connection connection) {
            this.connection = connection;
            this.jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        }

        void close(@Nullable String unlock) {
            SQLException unlockFailure = null;
            try {
                if (unlock != null) execute(connection, unlock);
                try (var bounded = connection.createStatement()) {
                    bounded.execute("RESET lock_timeout");
                }
            } catch (SQLException exception) {
                unlockFailure = exception;
                // Never return a session with an unknown lock state to the pool.
                try {
                    connection.abort(Runnable::run);
                } catch (SQLException abortFailure) {
                    exception.addSuppressed(abortFailure);
                }
            }
            try {
                connection.close();
            } catch (SQLException closeFailure) {
                if (unlockFailure == null) {
                    throw new IllegalStateException("Copy admission connection could not be closed", closeFailure);
                }
                unlockFailure.addSuppressed(closeFailure);
            }
            if (unlockFailure != null) {
                throw new IllegalStateException("Copy admission could not be released", unlockFailure);
            }
        }
    }

    /** Runs {@code SELECT function(2165,1)}: whether a {@code pg_try_*} lock was granted, and true for the others. */
    private static boolean execute(Connection connection, String function) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT " + function + "(2165,1)");
                var result = statement.executeQuery()) {
            return !(result.next() && Boolean.FALSE.equals(result.getObject(1)));
        }
    }
}
