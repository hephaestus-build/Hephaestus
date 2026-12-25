package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import liquibase.integration.spring.SpringLiquibase;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A pooled session cannot wait forever on a lock. Migrations, the LISTEN listeners and the copy fence's own waits are
 * unbounded.
 */
class BoundedLockWaitIntegrationTest extends BaseIntegrationTest {
    private static final long LOCK_KEY = 979_901L;
    /** The bound of one transaction in these tests, so that a wait past it needs no wait past the bound of the pool. */
    private static final Duration SHORT = Duration.ofMillis(200);

    private static final String LOCK_TIMEOUT = "SELECT setting::bigint FROM pg_settings WHERE name = 'lock_timeout'";

    @Autowired
    private DataSource dataSource;

    @Autowired
    private DataSourceProperties properties;

    @Autowired
    private SpringLiquibase liquibase;

    @Autowired
    private PersonDataCopyFence copyFence;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void shouldFailABlockedLockWithinTheBoundWhenAnotherSessionHoldsIt() throws Exception {
        try (var holder = unpooled();
                var held = holder.createStatement();
                var pooled = dataSource.getConnection();
                var blocked = pooled.createStatement()) {
            assertThat(milliseconds(pooled, "lock_timeout")).isPositive();
            pooled.setAutoCommit(false);
            blocked.execute(shortBound());
            held.execute("SELECT pg_advisory_lock(" + LOCK_KEY + ")");

            long started = System.nanoTime();
            assertThatExceptionOfType(SQLException.class)
                    .isThrownBy(() -> blocked.execute("SELECT pg_advisory_lock(" + LOCK_KEY + ")"))
                    .satisfies(failure -> assertThat(failure.getSQLState()).isEqualTo("55P03"));
            var waited = Duration.ofNanos(System.nanoTime() - started);
            pooled.rollback();
            assertThat(waited).isGreaterThanOrEqualTo(SHORT.minusMillis(20)).isLessThan(Duration.ofSeconds(5));
        }
    }

    @Test
    void shouldBoundOnlyThePoolAndNotMigrationsListenerSessionsOrACopyFenceLease() throws Exception {
        try (var listener = unpooled()) {
            assertThat(milliseconds(listener, "lock_timeout")).isZero();
        }
        var migrations = liquibase.getDataSource();
        assertThat(migrations).isNotSameAs(dataSource);
        try (var migration = migrations.getConnection()) {
            assertThat(milliseconds(migration, "lock_timeout")).isZero();
        }
        // The copy fence waits for running copies or an erasure to finish, however long that takes.
        try (var lease = copyFence.capture()) {
            assertThat(lease.jdbc().queryForObject(LOCK_TIMEOUT, Long.class)).isZero();
        }
    }

    @Test
    void shouldKeepRowValuesOutOfAMigrationErrorMessage() throws Exception {
        try (var migration = liquibase.getDataSource().getConnection();
                var statement = migration.createStatement()) {
            migration.setAutoCommit(false);
            try {
                statement.execute("CREATE TABLE public.migration_detail (id bigint PRIMARY KEY)");
                statement.execute("INSERT INTO public.migration_detail VALUES (" + LOCK_KEY + ")");

                assertThatExceptionOfType(SQLException.class)
                        .isThrownBy(() ->
                                statement.execute("INSERT INTO public.migration_detail VALUES (" + LOCK_KEY + ")"))
                        .satisfies(failure -> {
                            assertThat(failure.getSQLState()).isEqualTo("23505");
                            assertThat(failure.getMessage()).doesNotContain(Long.toString(LOCK_KEY));
                        });
            } finally {
                migration.rollback();
            }
        }
    }

    /**
     * Capture admission queues behind a running erasure, and the next erasure behind both: each waits past the bound
     * and is admitted once the erasure ends. So is a person who deletes their account meanwhile. The rest of each
     * transaction has the bound of the pool again.
     */
    @Test
    void shouldLetCaptureAdmissionAndOtherErasuresWaitPastTheBoundWhileAnErasureRuns() throws Exception {
        long bound;
        try (var pooled = dataSource.getConnection()) {
            bound = milliseconds(pooled, "lock_timeout");
        }
        var executor = Executors.newFixedThreadPool(3);
        try {
            var running = copyFence.erase();
            var capture = executor.submit(() -> boundAfter(copyFence::holdForCapture));
            try {
                awaitCopyFenceWaiters(1);
                var erasure = executor.submit(() -> boundAfter(copyFence::holdForErasure));
                awaitCopyFenceWaiters(2);
                var deletion = executor.submit(() -> boundAfter(copyFence::holdForErasureInRequest));
                awaitCopyFenceWaiters(3);
                Thread.sleep(SHORT.plusMillis(100)); // NOPMD - stays blocked past its bound
                assertThat(capture).isNotDone();
                assertThat(erasure).isNotDone();
                assertThat(deletion).isNotDone();

                running.close();
                assertThat(capture.get(10, TimeUnit.SECONDS)).isEqualTo(bound);
                assertThat(erasure.get(10, TimeUnit.SECONDS)).isEqualTo(bound);
                assertThat(deletion.get(10, TimeUnit.SECONDS)).isEqualTo(bound);
            } finally {
                running.close();
            }
        } finally {
            executor.shutdownNow();
        }
    }

    private @Nullable Long boundAfter(Runnable hold) {
        return transactions.execute(status -> {
            jdbc.execute(shortBound());
            hold.run();
            return jdbc.queryForObject(LOCK_TIMEOUT, Long.class);
        });
    }

    private static String shortBound() {
        return "SET LOCAL lock_timeout = '" + SHORT.toMillis() + "ms'";
    }

    private void awaitCopyFenceWaiters(int waiters) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT count(*) FROM pg_locks WHERE locktype='advisory' AND classid=2165 AND objid=1"
                                + " AND NOT granted",
                        Long.class))
                < waiters) {
            if (System.nanoTime() > deadline) throw new AssertionError("The copy fence has no waiting transaction");
            Thread.sleep(20); // NOPMD - poll interval of a bounded wait
        }
    }

    /** A session as the LISTEN listeners open one: a plain driver connection from the data source properties. */
    private Connection unpooled() throws SQLException {
        return DriverManager.getConnection(
                properties.determineUrl(), properties.determineUsername(), properties.determinePassword());
    }

    private static long milliseconds(Connection connection, String setting) throws SQLException {
        try (var result = connection
                .createStatement()
                .executeQuery("SELECT setting::bigint FROM pg_settings WHERE name = '" + setting + "'")) {
            result.next();
            return result.getLong(1);
        }
    }
}
