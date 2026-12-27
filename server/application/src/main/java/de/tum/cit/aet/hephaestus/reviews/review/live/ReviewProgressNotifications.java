package de.tum.cit.aet.hephaestus.reviews.review.live;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.postgresql.PGConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.stereotype.Component;

/**
 * Wakes this server's streams when a transaction that changed a review commits. The triggers of the review tables send
 * the notification, so each writer on each server reaches it. The one connection is outside the application pool.
 * PostgreSQL keeps nothing for a listener that is away, so each connect wakes every stream.
 */
@Component
@ConditionalOnServerRole
class ReviewProgressNotifications {
    static final String CHANNEL = "review_progress";

    /** One statement changed more reviews than the trigger names one by one. */
    static final String MANY = "*";

    static final String APPLICATION_NAME = "hephaestus-review-progress";
    private static final int WAIT_MILLIS = 10_000;
    private static final Logger log = LoggerFactory.getLogger(ReviewProgressNotifications.class);

    private final ReviewProgressHub hub;
    private final DataSourceProperties dataSource;
    private final Counter received;
    private final Counter failed;
    private volatile boolean running = true;
    private @Nullable Thread thread;
    private @Nullable Connection listening;

    ReviewProgressNotifications(ReviewProgressHub hub, DataSourceProperties dataSource, MeterRegistry meters) {
        this.hub = hub;
        this.dataSource = dataSource;
        this.received = counter(meters, "received");
        this.failed = counter(meters, "failed");
    }

    @PostConstruct
    synchronized void startListening() {
        if (thread == null && running) {
            thread = Thread.ofPlatform()
                    .name("review-progress-listener")
                    .daemon(true)
                    .start(this::listen);
        }
    }

    private void listen() {
        long backoffMillis = 1000;
        while (running) {
            try (var connection = DriverManager.getConnection(
                            dataSource.determineUrl(), dataSource.determineUsername(), dataSource.determinePassword());
                    var statement = connection.createStatement()) {
                connection.setClientInfo("ApplicationName", APPLICATION_NAME);
                statement.execute("LISTEN " + CHANNEL);
                synchronized (this) {
                    if (!running) return;
                    listening = connection;
                }
                hub.wakeAll();
                PGConnection notifications = connection.unwrap(PGConnection.class);
                backoffMillis = 1000;
                while (running) {
                    var arrived = notifications.getNotifications(WAIT_MILLIS);
                    if (arrived != null) for (var notification : arrived) onNotification(notification.getParameter());
                    statement.execute("SELECT 1");
                }
            } catch (SQLException | RuntimeException failure) {
                if (!running) return;
                failed.increment();
                log.warn(
                        "Review progress notifications disconnected: error={}",
                        failure.getClass().getSimpleName());
                try {
                    Thread.sleep(backoffMillis);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
                backoffMillis = Math.min(30_000, backoffMillis * 2);
            } finally {
                synchronized (this) {
                    listening = null;
                }
            }
        }
    }

    void onNotification(String payload) {
        if (payload.equals(MANY)) hub.wakeAll();
        else
            try {
                hub.wake(UUID.fromString(payload));
            } catch (IllegalArgumentException invalid) {
                failed.increment();
                log.warn("Ignoring a review progress notification that names no review");
                return;
            }
        received.increment();
    }

    /** Closes the connection too: an interrupt alone does not end a read from its socket. */
    @PreDestroy
    synchronized void shutdown() {
        running = false;
        if (thread != null) thread.interrupt();
        if (listening != null) {
            try {
                listening.close();
            } catch (SQLException failure) {
                log.warn("Review progress listener close failed", failure);
            }
        }
    }

    private static Counter counter(MeterRegistry meters, String outcome) {
        return Counter.builder(PracticeMetrics.REVIEW_STREAM_WAKES)
                .description("Wakes of the streams of running reviews through PostgreSQL")
                .tag("outcome", outcome)
                .register(meters);
    }
}
