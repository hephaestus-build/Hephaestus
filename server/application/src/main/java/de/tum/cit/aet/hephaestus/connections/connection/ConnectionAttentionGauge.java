package de.tum.cit.aet.hephaestus.connections.connection;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.events.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.metrics.ConnectionMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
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

    /** One aggregate read, also a failed one, serves every series of a scrape. */
    private final LoadingCache<String, Optional<List<ConnectionRepository.AttentionCount>>> sample;

    /** Null until the first read succeeds; the gauge is NaN then, because 0 says that no connection waits. */
    private volatile @Nullable List<ConnectionRepository.AttentionCount> latest;

    public ConnectionAttentionGauge(ConnectionRepository connections, MeterRegistry meters, Clock clock) {
        this.connections = connections;
        this.sample = Caffeine.newBuilder()
                .maximumSize(1)
                .expireAfterWrite(Duration.ofSeconds(10))
                .ticker(() -> TimeUnit.MILLISECONDS.toNanos(clock.millis()))
                .build(ignored -> read());
        for (IntegrationKind kind : IntegrationKind.values()) {
            for (Problem problem : Problem.values()) {
                Gauge.builder(ConnectionMetrics.CONNECTION_ATTENTION, () -> count(kind, problem))
                        .description("Active connections with a problem that an admin must solve")
                        .tag("kind", kind.name().toLowerCase(Locale.ROOT))
                        .tag("problem", problem.name().toLowerCase(Locale.ROOT))
                        .register(meters);
            }
        }
    }

    private Optional<List<ConnectionRepository.AttentionCount>> read() {
        try {
            latest = connections.countAttentionByKindAndProblem();
        } catch (RuntimeException e) {
            // Keep the last values: a failed read must not end an alert or restart its hour.
            log.atWarn()
                    .addKeyValue("event.name", "integration.attention.count_failed")
                    .addKeyValue("error.type", e.getClass().getName())
                    .log("Connection attention count failed; the gauge keeps its last values");
        }
        return Optional.ofNullable(latest);
    }

    private double count(IntegrationKind kind, Problem problem) {
        return sample.get("attention")
                .map(counts -> (double) counts.stream()
                        .filter(count -> count.kind() == kind && count.problem() == problem)
                        .mapToLong(ConnectionRepository.AttentionCount::amount)
                        .sum())
                .orElse(Double.NaN);
    }
}
