package de.tum.cit.aet.hephaestus.connections.removal;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionMetricNames;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;

/** One aggregate read per scrape window; no per-resource identifiers enter a metric label. */
@Component
@ConditionalOnServerRole
public final class ProviderResourceRemovalMetrics {
    private final ProviderResourceOperationRepository operations;
    private final Cache<String, Map<String, Long>> samples = Caffeine.newBuilder()
            .maximumSize(1)
            .expireAfterWrite(Duration.ofSeconds(10))
            .build();

    public ProviderResourceRemovalMetrics(ProviderResourceOperationRepository operations, MeterRegistry meters) {
        this.operations = operations;
        for (IntegrationKind kind : IntegrationKind.values()) {
            for (ProviderResourceOperation.State state : ProviderResourceOperation.State.values()) {
                Gauge.builder(
                                ConnectionMetricNames.INTEGRATION_PROVIDER_REMOVAL_OPEN,
                                this,
                                owner -> owner.open(kind, state))
                        .description("Provider resources whose removal or registration is unresolved")
                        .tag("kind", kind.path())
                        .tag("state", state.name().toLowerCase(Locale.ROOT))
                        .register(meters);
            }
        }
    }

    private double open(IntegrationKind kind, ProviderResourceOperation.State state) {
        Map<String, Long> sample = samples.get("open", ignored -> {
            Map<String, Long> values = new HashMap<>();
            for (var count : operations.countOpenByKindAndState())
                values.put(key(count.getKind(), count.getState()), count.getAmount());
            return values;
        });
        return sample.getOrDefault(key(kind, state), 0L).doubleValue();
    }

    private static String key(IntegrationKind kind, ProviderResourceOperation.State state) {
        return kind.name() + "/" + state.name();
    }
}
