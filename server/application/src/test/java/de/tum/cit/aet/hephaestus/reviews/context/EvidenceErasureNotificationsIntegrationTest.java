package de.tum.cit.aet.hephaestus.reviews.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.postgresql.PGConnection;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** A purge or an erasure wakes every server's reconcile when it commits, and never before. */
@Isolated("a purge wakes every listener of the instance")
class EvidenceErasureNotificationsIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private DataSourceProperties dataSource;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EvidenceFolderPersonDataCatalog copies;

    @Autowired
    private PlatformTransactionManager transactions;

    @Test
    void shouldWakeTheReconcileOnlyAfterThePurgeCommits() throws Exception {
        var woken = new Semaphore(0);
        var notifications = new EvidenceErasureNotifications(dataSource);
        try {
            notifications.subscribe(woken::release);
            // The listener connects on its own thread; a wake-up before it listens would be lost.
            await().atMost(Duration.ofSeconds(10))
                    .until(() -> Boolean.TRUE.equals(jdbc.queryForObject(
                            "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database() AND application_name=? AND query IN (?, 'SELECT 1') AND state='idle')",
                            Boolean.class,
                            EvidenceErasureNotifications.APPLICATION_NAME,
                            "LISTEN " + EvidenceErasureNotifications.CHANNEL)));
            var rolledBack = new TransactionTemplate(transactions);
            assertThat(heardUntilMarker(() -> rolledBack.executeWithoutResult(status -> {
                        copies.deleteWorkspaceData(-1L);
                        status.setRollbackOnly();
                    })))
                    .as("a rolled-back purge wakes nobody")
                    .isEmpty();
            // The marker itself is one wake-up, so the next one belongs to the committed purge.
            assertThat(woken.tryAcquire(10, TimeUnit.SECONDS)).isTrue();
            assertThat(woken.availablePermits()).isZero();

            new TransactionTemplate(transactions).executeWithoutResult(status -> copies.deleteWorkspaceData(-1L));

            assertThat(woken.tryAcquire(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            notifications.destroy();
        }
    }

    /** Runs {@code action}, then reads what the channel delivers up to a marker sent after the action ended. */
    private List<String> heardUntilMarker(Runnable action) throws SQLException {
        String marker = UUID.randomUUID().toString();
        try (var connection = DriverManager.getConnection(
                        dataSource.determineUrl(), dataSource.determineUsername(), dataSource.determinePassword());
                var statement = connection.createStatement()) {
            statement.execute("LISTEN " + EvidenceErasureNotifications.CHANNEL);
            action.run();
            // PostgreSQL delivers in commit order, so a wake-up of the action arrives before the marker.
            statement.execute("SELECT pg_notify('" + EvidenceErasureNotifications.CHANNEL + "', '" + marker + "')");
            var heard = new ArrayList<String>();
            var channel = connection.unwrap(PGConnection.class);
            for (int read = 0; read < 10; read++) {
                var received = channel.getNotifications(1000);
                if (received == null) continue;
                for (var notification : received) {
                    if (notification.getParameter().equals(marker)) return heard;
                    heard.add(notification.getParameter());
                }
            }
            throw new AssertionError("the channel delivers the marker");
        }
    }
}
