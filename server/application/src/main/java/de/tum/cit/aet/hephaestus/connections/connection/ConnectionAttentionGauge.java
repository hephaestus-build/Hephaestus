package de.tum.cit.aet.hephaestus.connections.connection;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.events.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.metrics.ConnectionMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Counts the connections that wait for an admin, such as one whose token the provider refuses. It reads the stored
 * state, so a restart keeps the count and a replaced token ends it. The labels name no workspace and no connection.
 */
@Component
@ConditionalOnServerRole
public final class ConnectionAttentionGauge {

    /** One aggregate read serves every series of a scrape. */
    private final LoadingCache<String, List<ConnectionRepository.AttentionCount>> sample;

    public ConnectionAttentionGauge(ConnectionRepository connections, MeterRegistry meters) {
        this.sample = Caffeine.newBuilder()
                .maximumSize(1)
                .expireAfterWrite(Duration.ofSeconds(10))
                .build(ignored -> connections.countAttentionByKindAndProblem());
        for (IntegrationKind kind : IntegrationKind.values()) {
            for (Problem problem : Problem.values()) {
                Gauge.builder(ConnectionMetrics.CONNECTION_ATTENTION, this, gauge -> gauge.count(kind, problem))
                        .description("Active connections with a problem that an admin must solve")
                        .tag("kind", kind.name().toLowerCase(Locale.ROOT))
                        .tag("problem", problem.name().toLowerCase(Locale.ROOT))
                        .register(meters);
            }
        }
    }

    private double count(IntegrationKind kind, Problem problem) {
        return sample.get("attention").stream()
                .filter(count -> count.kind() == kind && count.problem() == problem)
                .mapToLong(ConnectionRepository.AttentionCount::amount)
                .sum();
    }
}
