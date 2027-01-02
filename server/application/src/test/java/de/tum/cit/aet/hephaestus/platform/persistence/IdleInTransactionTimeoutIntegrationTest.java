package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.platform.web.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import jakarta.persistence.EntityManager;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The database ends a pooled session that sits idle in a transaction past the limit. The caller sees that failure,
 * never a rollback error that hides it. Migrations and the LISTEN listeners have no limit.
 */
class IdleInTransactionTimeoutIntegrationTest extends BaseIntegrationTest {
    private static final String IDLE_LIMIT =
            "SELECT setting::bigint FROM pg_settings WHERE name = 'idle_in_transaction_session_timeout'";

    @Autowired
    private DataSource dataSource;

    @Autowired
    private DataSourceProperties properties;

    @Autowired
    private SpringLiquibase liquibase;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManager entityManager;

    @Test
    void shouldLimitOnlyPooledSessionsToAMinuteIdleInATransaction() throws Exception {
        try (var pooled = dataSource.getConnection()) {
            assertThat(milliseconds(pooled)).isEqualTo(TimeUnit.MINUTES.toMillis(1));
        }
        try (var listener = unpooled()) {
            assertThat(milliseconds(listener)).isZero();
        }
        try (var migration = liquibase.getDataSource().getConnection()) {
            assertThat(milliseconds(migration)).isZero();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldAnswerASessionEndedForIdlingWithItsOwnFailureNotARollbackError(boolean throughJpa) throws Exception {
        var backend = new AtomicReference<Integer>();
        Throwable failure = catchThrowable(() -> transactions.executeWithoutResult(status -> {
            idleLimitOfThisTransaction("200ms");
            int pid = Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
            backend.set(pid);
            // The session stays idle while another connection watches PostgreSQL end it.
            await().atMost(Duration.ofSeconds(10))
                    .pollInterval(Duration.ofMillis(100))
                    .until(() -> !running(pid));
            if (throughJpa) entityManager.createNativeQuery("SELECT 1").getSingleResult();
            else jdbc.queryForObject("SELECT 1", Integer.class);
        }));

        assertThat(sqlStates(failure)).contains("25P03");
        // A transaction left idle for a minute is a defect, not an outage: the inbox counts its retries and then keeps
        // the event as a failed event, and a scheduled job logs it as an error.
        assertThat(TransientFailures.isTransient(failure)).isFalse();
        assertThat(running(Objects.requireNonNull(backend.get())))
                .as("the ended backend is gone")
                .isFalse();
        assertThat(jdbc.queryForObject("SELECT 1", Integer.class)).isEqualTo(1);
    }

    /** The configured limit is a minute; a test transaction lowers it for itself only. */
    private void idleLimitOfThisTransaction(String limit) {
        jdbc.execute("SET LOCAL idle_in_transaction_session_timeout = '" + limit + "'");
    }

    /** Whether PostgreSQL still runs the backend, read through a connection outside the pool. */
    private boolean running(int backend) throws SQLException {
        try (var observer = unpooled();
                var query = observer.prepareStatement("SELECT count(*) FROM pg_stat_activity WHERE pid = ?")) {
            query.setInt(1, backend);
            try (var result = query.executeQuery()) {
                result.next();
                return result.getLong(1) > 0;
            }
        }
    }

    private static List<String> sqlStates(Throwable failure) {
        var states = new ArrayList<String>();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getSQLState() != null) states.add(sql.getSQLState());
        }
        return states;
    }

    /** A session as the LISTEN listeners open one: a plain driver connection from the data source properties. */
    private Connection unpooled() throws SQLException {
        return DriverManager.getConnection(
                properties.determineUrl(), properties.determineUsername(), properties.determinePassword());
    }

    private static long milliseconds(Connection connection) throws SQLException {
        try (var result = connection.createStatement().executeQuery(IDLE_LIMIT)) {
            result.next();
            return result.getLong(1);
        }
    }
}
