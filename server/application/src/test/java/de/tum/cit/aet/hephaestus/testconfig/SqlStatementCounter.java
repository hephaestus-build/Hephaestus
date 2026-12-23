package de.tum.cit.aet.hephaestus.testconfig;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Counts the SQL that reaches JDBC, including SQL that does not pass through Hibernate: each preparation, and each
 * string that a plain statement runs or queues for a batch. A measurement counts only the data sources that this
 * counter wraps: those of its own Spring context, not those of another cached context.
 */
public class SqlStatementCounter implements BeanPostProcessor {
    /** The measurement on this thread, with the counter that owns it. */
    private static final ThreadLocal<Active> ACTIVE = new ThreadLocal<>();

    /** Receivers submit storage to a fresh virtual thread and join it before returning. */
    private static final InheritableThreadLocal<AtomicReference<@Nullable Active>> FAMILY =
            new InheritableThreadLocal<>();

    /** A worker thread whose statements a test measures from its own thread. */
    private final AtomicReference<@Nullable Worker> worker = new AtomicReference<>();

    /** What an owner policy reads on the connection, and whether the transaction may write. */
    private static final String OWNER =
            "SELECT public.current_owner_account(), current_setting('transaction_read_only') = 'on'";

    /** Counts only the statements of this thread during the block; child threads are not included. */
    public <T> Measurement<T> measure(Supplier<T> read) {
        return measure(read, false);
    }

    /** Includes new child threads. The caller must join the work it wants to measure before returning. */
    public <T> Measurement<T> measureIncludingChildren(Supplier<T> read) {
        if (ACTIVE.get() != null || FAMILY.get() != null)
            throw new IllegalStateException("SQL measurements cannot be nested");
        var counter = new Counter(false);
        var family = new AtomicReference<@Nullable Active>(new Active(this, counter));
        FAMILY.set(family);
        try {
            return new Measurement<>(read.get(), List.copyOf(counter.sent));
        } finally {
            // A longer-lived child must neither retain the Spring context nor record a later request.
            family.set(null);
            FAMILY.remove();
        }
    }

    /** Like {@link #measure}, and reads for each statement the owner and read-only state of its transaction. */
    public <T> Measurement<T> measureOwners(Supplier<T> read) {
        return measure(read, true);
    }

    /**
     * The statements of the worker thread while the block runs on this one, each with the owner and read-only state of
     * its transaction. A worker thread runs reads that the block only triggers. Another thread with the same name is not
     * measured.
     */
    public <T> Measurement<T> measureOwnersOn(Thread thread, Supplier<T> block) {
        Counter counter = new Counter(true);
        if (!worker.compareAndSet(null, new Worker(thread, counter))) {
            throw new IllegalStateException("Only one worker thread can be measured at a time");
        }
        try {
            T value = block.get();
            return new Measurement<>(value, List.copyOf(counter.sent));
        } finally {
            worker.set(null);
        }
    }

    private <T> Measurement<T> measure(Supplier<T> read, boolean owners) {
        if (ACTIVE.get() != null) throw new IllegalStateException("SQL measurements cannot be nested");
        Counter counter = new Counter(owners);
        ACTIVE.set(new Active(this, counter));
        try {
            T value = read.get();
            return new Measurement<>(value, List.copyOf(counter.sent));
        } finally {
            ACTIVE.remove();
        }
    }

    public record Measurement<T>(T value, List<Sent> sent) {
        public List<String> sql() {
            return sent.stream().map(Sent::sql).toList();
        }

        public long statements() {
            return sent.size();
        }
    }

    /**
     * One statement. When the measurement reads owners: the owner that {@code public.current_owner_account()}
     * returned on its connection just before, and whether its transaction was read-only. Otherwise no owner and not
     * read-only.
     */
    public record Sent(
            String sql,
            @Nullable Long owner,
            boolean readOnly,
            @Nullable String transaction) {}

    private record Worker(Thread thread, Counter counter) {}

    private record Active(SqlStatementCounter owner, Counter counter) {}

    private static class Counter {
        private final boolean owners;
        // Whole-request traces can record thousands of statements. The worker variant also
        // needs a safe snapshot from its observer thread.
        private final List<Sent> sent = Collections.synchronizedList(new ArrayList<>());

        Counter(boolean owners) {
            this.owners = owners;
        }

        void add(String sql, Connection connection) throws SQLException {
            if (!owners) {
                sent.add(new Sent(sql, null, false, null));
                return;
            }
            try (Statement probe = connection.createStatement();
                    ResultSet row = probe.executeQuery(OWNER)) {
                row.next();
                long owner = row.getLong(1);
                sent.add(new Sent(
                        sql,
                        row.wasNull() ? null : owner,
                        row.getBoolean(2),
                        TransactionSynchronizationManager.getCurrentTransactionName()));
            }
        }
    }

    private @Nullable Counter current() {
        Active measuring = ACTIVE.get();
        if (measuring != null) return measuring.owner().equals(this) ? measuring.counter() : null;
        var family = FAMILY.get();
        var inherited = family == null ? null : family.get();
        if (inherited != null && inherited.owner().equals(this)) return inherited.counter();
        Worker measured = worker.get();
        return measured != null && measured.thread().equals(Thread.currentThread()) ? measured.counter() : null;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String name) {
        return bean instanceof DataSource source ? new CountingDataSource(source) : bean;
    }

    private class CountingDataSource extends DelegatingDataSource {
        CountingDataSource(DataSource source) {
            super(source);
        }

        @Override
        public Connection getConnection() throws SQLException {
            return count(super.getConnection());
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            return count(super.getConnection(username, password));
        }

        private Connection count(Connection connection) {
            return (Connection) Proxy.newProxyInstance(
                    Connection.class.getClassLoader(), new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                        if (method.getName().startsWith("prepare")) record(connection, args);
                        Object result = invoke(connection, method, args);
                        return result instanceof Statement statement
                                        && method.getName().equals("createStatement")
                                ? countPlain(connection, statement)
                                : result;
                    });
        }

        /** A plain statement names its SQL only when it runs it, or when it queues it for a batch. */
        private Statement countPlain(Connection connection, Statement statement) {
            return (Statement) Proxy.newProxyInstance(
                    Statement.class.getClassLoader(), new Class<?>[] {Statement.class}, (proxy, method, args) -> {
                        if (method.getName().startsWith("execute")
                                || method.getName().equals("addBatch")) {
                            record(connection, args);
                        }
                        return invoke(statement, method, args);
                    });
        }

        private void record(Connection connection, Object @Nullable [] args) throws SQLException {
            Counter counter = current();
            if (counter != null && args != null && args.length > 0 && args[0] instanceof String sql) {
                counter.add(sql, connection);
            }
        }

        private static @Nullable Object invoke(Object target, Method method, Object @Nullable [] args)
                throws Throwable {
            try {
                return method.invoke(target, args);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            }
        }
    }
}
