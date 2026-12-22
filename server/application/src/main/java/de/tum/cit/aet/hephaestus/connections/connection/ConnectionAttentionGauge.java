package de.tum.cit.aet.hephaestus.connections.connection;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.metrics.ConnectionMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Counts the connections that wait for an admin, such as one whose token the provider refuses. It reads the stored
 * state, so a restart keeps the count and a replaced token ends it. The labels name no workspace and no connection.
 */
@Component
@ConditionalOnServerRole
public final class ConnectionAttentionGauge {

    private static final Logger log = LoggerFactory.getLogger(ConnectionAttentionGauge.class);

    private final ConnectionRepository connections;
    private final ActiveWorkspaceIds workspaces;

    /** One problem of one connection. A connection with two problems counts once for each. */
    private record WaitingConnection(long workspaceId, IntegrationKind kind, ConnectionProblemType problem) {}

    /** One read, also a failed one, serves every series of a scrape. */
    private final LoadingCache<String, Optional<List<WaitingConnection>>> sample;

    /** Null until the first read succeeds; the gauge is NaN then, because 0 says that no connection waits. */
    private volatile @Nullable List<WaitingConnection> latest;

    public ConnectionAttentionGauge(
            ConnectionRepository connections, ActiveWorkspaceIds workspaces, MeterRegistry meters, Clock clock) {
        this.connections = connections;
        this.workspaces = workspaces;
        this.sample = Caffeine.newBuilder()
                .maximumSize(1)
                .expireAfterWrite(Duration.ofSeconds(10))
                .ticker(() -> TimeUnit.MILLISECONDS.toNanos(clock.millis()))
                .build(ignored -> read());
        for (IntegrationKind kind : IntegrationKind.values()) {
            for (ConnectionProblemType problem : ConnectionProblemType.values()) {
                Gauge.builder(ConnectionMetrics.CONNECTION_ATTENTION, () -> count(kind, problem))
                        .description("Active connections with a problem that an admin must solve")
                        .tag("kind", kind.name().toLowerCase(Locale.ROOT))
                        .tag("problem", problem.name().toLowerCase(Locale.ROOT))
                        .register(meters);
            }
        }
    }

    private Optional<List<WaitingConnection>> read() {
        try {
            latest = waiting();
        } catch (RuntimeException e) {
            // Keep the last values: a failed read must not end an alert or restart its hour.
            log.atWarn()
                    .addKeyValue("event.name", "integration.attention.count_failed")
                    .addKeyValue("error.type", e.getClass().getName())
                    .log("Connection attention count failed; the gauge keeps its last values");
        }
        return Optional.ofNullable(latest);
    }

    /** A suspended workspace does not sync, and a disconnected connection needs nothing, so neither counts. */
    private List<WaitingConnection> waiting() {
        var found = connections.findActiveRows().stream()
                .flatMap(connection -> connection.problems().stream()
                        .map(problem ->
                                new WaitingConnection(connection.workspaceId(), connection.kind(), problem.type())))
                .toList();
        if (found.isEmpty()) return found;
        var active = Set.copyOf(workspaces.activeWorkspaceIds());
        return found.stream()
                .filter(connection -> active.contains(connection.workspaceId()))
                .toList();
    }

    private double count(IntegrationKind kind, ConnectionProblemType problem) {
        return sample.get("attention")
                .map(waiting -> (double) waiting.stream()
                        .filter(connection -> connection.kind() == kind && connection.problem() == problem)
                        .count())
                .orElse(Double.NaN);
    }
}
