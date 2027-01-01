package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.function.Supplier;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.postgresql.PGConnection;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DelegatingDataSource;

/**
 * Lets two transactions meet in PostgreSQL and fails when they stop each other
 * (docs/contributor/transactions.mdx § 6). Each runs on a thread of its own. The first stops after a statement that the
 * test names, so it holds the locks that it has by then. The second runs until it stops too, waits for the first, or
 * ends. Then both go on.
 *
 * <p>A deadlock fails the test also when the code catches it and tries again, and also when a constraint that is checked
 * at the commit meets it. A transaction that decides before its
 * lock shows in the rows: stop it after the read, let the second change what it read, and check what the first wrote.
 */
public class MeetingTransactions implements BeanPostProcessor {
    private static final Duration PATIENCE = Duration.ofSeconds(30);
    private static final String DEADLOCK = "40P01";

    /** The transaction that this thread runs. Every other thread gets its connections as they are. */
    private static final ThreadLocal<@Nullable Side> SIDE = new ThreadLocal<>();

    private @Nullable JdbcTemplate observer;

    /** One of the two: what it runs, and a part of the SQL text after which it stops. */
    public record Tx<T>(Supplier<T> work, @Nullable String stopAfter) {
        public static <T> Tx<T> stopping(Supplier<T> work, String stopAfter) {
            return new Tx<>(work, stopAfter);
        }

        public static <T> Tx<T> running(Supplier<T> work) {
            return new Tx<>(work, null);
        }
    }

    /**
     * What each of the two returned, and whether the second waited for a lock of the first, also behind another
     * session.
     */
    public record Outcome<A, B>(boolean secondWaited, A first, B second) {}

    /** What each of the three returned, and whether the second waited for the first. */
    public record OutcomeOfThree<A, B, C>(boolean secondWaited, A first, B second, C third) {}

    /** Meets the two twice, once with each of them first. {@code fresh} makes the rows before each time. */
    public void meetInBothOrders(Runnable fresh, Tx<?> one, Tx<?> other) {
        fresh.run();
        meet(one, other);
        fresh.run();
        meet(other, one);
    }

    public <A, B> Outcome<A, B> meet(Tx<A> first, Tx<B> second) {
        var one = new Side("first", first.stopAfter());
        var two = new Side("second", second.stopAfter());
        CompletableFuture<A> ran = new CompletableFuture<>();
        CompletableFuture<B> met = new CompletableFuture<>();
        boolean waited;
        try {
            startFirst(one, first, ran);
            waited = startNext(two, second, met, one);
        } catch (Throwable failure) {
            letGoAfter(failure, one, two);
            throw failure;
        }
        finish(one, two);
        return new Outcome<>(waited, ran.join(), met.join());
    }

    /**
     * Also starts a third when the second has stopped, waits, or has ended. The first goes on when the third has come
     * as far. Use it for a circle in which each of three waits for the next one.
     */
    public <A, B, C> OutcomeOfThree<A, B, C> meet(Tx<A> first, Tx<B> second, Tx<C> third) {
        var one = new Side("first", first.stopAfter());
        var two = new Side("second", second.stopAfter());
        var three = new Side("third", third.stopAfter());
        CompletableFuture<A> ran = new CompletableFuture<>();
        CompletableFuture<B> met = new CompletableFuture<>();
        CompletableFuture<C> joined = new CompletableFuture<>();
        boolean waited;
        try {
            startFirst(one, first, ran);
            waited = startNext(two, second, met, one);
            startNext(three, third, joined, one, two);
        } catch (Throwable failure) {
            letGoAfter(failure, one, two, three);
            throw failure;
        }
        finish(one, two, three);
        return new OutcomeOfThree<>(waited, ran.join(), met.join(), joined.join());
    }

    private static <T> void startFirst(Side side, Tx<T> tx, CompletableFuture<T> result) {
        side.start(tx.work(), result);
        Awaitility.await().atMost(PATIENCE).until(() -> side.stopped() || result.isDone());
        if (!side.stopped()) throw side.neverStopped(result);
    }

    /** Whether it waits for one of the earlier ones. */
    private <T> boolean startNext(Side side, Tx<T> tx, CompletableFuture<T> result, Side... earlier) {
        side.start(tx.work(), result);
        Awaitility.await()
                .atMost(PATIENCE)
                .until(() -> side.stopped()
                        || result.isDone()
                        || Stream.of(earlier).anyMatch(holder -> waits(side, holder)));
        boolean waited = !side.stopped() && !result.isDone();
        if (tx.stopAfter() != null && !side.stopped() && !waited) throw side.neverStopped(result);
        return waited;
    }

    private static void letGoAfter(Throwable failure, Side... sides) {
        try {
            letGo(sides);
        } catch (AssertionError hanging) {
            failure.addSuppressed(hanging);
        }
    }

    private static void finish(Side... sides) {
        letGo(sides);
        for (Side side : sides) side.failOnDeadlock();
    }

    /** Lets all go on and waits for them, so none still holds a lock when the next test starts. */
    private static void letGo(Side... sides) {
        for (Side side : sides) side.goOn();
        // Waits for each of them, also after one that does not end.
        var hanging = Stream.of(sides)
                .filter(side -> !side.ended())
                .map(side -> side.name)
                .toList();
        if (!hanging.isEmpty())
            throw new AssertionError("The " + String.join(" and the ", hanging) + " transaction does not end");
    }

    private boolean waits(Side waiting, Side holder) {
        return Boolean.TRUE.equals(Objects.requireNonNull(observer)
                .queryForObject("""
                WITH RECURSIVE waits_for(pid) AS (
                    SELECT unnest(pg_blocking_pids(waiting)) FROM unnest(?::int[]) waiting
                    UNION
                    SELECT unnest(pg_blocking_pids(waits_for.pid)) FROM waits_for
                )
                SELECT EXISTS (SELECT FROM waits_for WHERE pid = ANY (?::int[]))
                """, Boolean.class, waiting.sessions(), holder.sessions()));
    }

    private static final class Side {
        private final String name;
        private final @Nullable String stopAfter;
        private final CountDownLatch reached = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);
        private final Set<Integer> pids = ConcurrentHashMap.newKeySet();
        private volatile @Nullable String deadlocked;
        private @Nullable Thread thread;

        Side(String name, @Nullable String stopAfter) {
            this.name = name;
            this.stopAfter = stopAfter;
        }

        <T> void start(Supplier<T> work, CompletableFuture<T> result) {
            var organization = OrganizationContext.current();
            thread = Thread.startVirtualThread(() -> {
                SIDE.set(this);
                try {
                    result.complete(
                            organization.isPresent() ? organization.get().bind().call(work::get) : work.get());
                } catch (Throwable failure) {
                    result.completeExceptionally(failure);
                } finally {
                    SIDE.remove();
                }
            });
        }

        /** Whether it ended in time, or never started. */
        boolean ended() {
            if (thread == null) return true;
            try {
                return thread.join(PATIENCE);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        }

        boolean stopped() {
            return reached.getCount() == 0;
        }

        void goOn() {
            released.countDown();
        }

        String sessions() {
            return pids.toString().replace('[', '{').replace(']', '}');
        }

        void ran(String sql) {
            if (stopAfter == null || released.getCount() == 0 || !sql.contains(stopAfter)) return;
            reached.countDown();
            try {
                // The caller always releases, also when it fails.
                released.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        }

        void failed(String sql, Throwable failure) {
            if (failure instanceof SQLException refused && DEADLOCK.equals(refused.getSQLState())) deadlocked = sql;
        }

        AssertionError neverStopped(CompletableFuture<?> result) {
            var problem =
                    new AssertionError("The " + name + " transaction ended and ran no statement with: " + stopAfter);
            if (result.isCompletedExceptionally()) problem.initCause(result.exceptionNow());
            return problem;
        }

        void failOnDeadlock() {
            if (deadlocked != null)
                throw new AssertionError("The transactions stop each other: they take the same locks in opposite"
                        + " orders. PostgreSQL ended the " + name + " one at: " + deadlocked);
        }
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String name) {
        if (!(bean instanceof DataSource source)) return bean;
        if (observer == null) observer = new JdbcTemplate(source);
        return new MetDataSource(source);
    }

    private static final class MetDataSource extends DelegatingDataSource {
        MetDataSource(DataSource source) {
            super(source);
        }

        @Override
        public Connection getConnection() throws SQLException {
            return watch(super.getConnection());
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            return watch(super.getConnection(username, password));
        }

        private static Connection watch(Connection connection) throws SQLException {
            Side side = SIDE.get();
            if (side == null) return connection;
            side.pids.add(connection.unwrap(PGConnection.class).getBackendPID());
            return proxy(Connection.class, (method, args) -> {
                Object result;
                try {
                    result = invoke(connection, method, args);
                } catch (SQLException failure) {
                    side.failed(method.getName(), failure);
                    throw failure;
                }
                String sql = args != null && args.length > 0 && args[0] instanceof String text ? text : "";
                return switch (result) {
                    case CallableStatement call -> watch(CallableStatement.class, call, sql, side);
                    case PreparedStatement prepared -> watch(PreparedStatement.class, prepared, sql, side);
                    case Statement plain -> watch(Statement.class, plain, sql, side);
                    case null, default -> result;
                };
            });
        }

        private static <S extends Statement> S watch(Class<S> type, S statement, String prepared, Side side) {
            return proxy(type, (method, args) -> {
                if (!method.getName().startsWith("execute")) return invoke(statement, method, args);
                // A plain statement names its SQL only when it runs it.
                String sql = args != null && args.length > 0 && args[0] instanceof String text ? text : prepared;
                Object result;
                try {
                    result = invoke(statement, method, args);
                } catch (SQLException failure) {
                    side.failed(sql, failure);
                    throw failure;
                }
                side.ran(sql);
                return result;
            });
        }

        private interface Call {
            @Nullable
            Object on(Method method, @Nullable Object @Nullable [] args) throws Throwable;
        }

        private static <T> T proxy(Class<T> type, Call call) {
            return type.cast(Proxy.newProxyInstance(
                    type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> call.on(method, args)));
        }

        private static @Nullable Object invoke(Object target, Method method, @Nullable Object @Nullable [] args)
                throws Throwable {
            try {
                return method.invoke(target, args);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            }
        }
    }
}
