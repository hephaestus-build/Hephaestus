package de.tum.cit.aet.hephaestus.connections.repair;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.metrics.ConnectionMetrics;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Removal;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/** One aggregate read per scrape window; no per-resource identifiers enter a metric label. */
@Component
@ConditionalOnServerRole
public final class ProviderResourceRepairMetrics {
    private static final String DISCOVERY_UNCONFIRMED = "discovery_unconfirmed";
    private static final String INTERNAL_ERROR = "internal_error";

    private final ProviderResourceRepairRepository repairs;
    private final MeterRegistry meters;
    private final Cache<String, Map<String, Long>> samples = Caffeine.newBuilder()
            .maximumSize(1)
            .expireAfterWrite(Duration.ofSeconds(10))
            .build();

    public ProviderResourceRepairMetrics(ProviderResourceRepairRepository repairs, MeterRegistry meters) {
        this.repairs = repairs;
        this.meters = meters;
        for (IntegrationKind kind : IntegrationKind.values()) {
            for (ProviderResourceRepair.State state : ProviderResourceRepair.State.values()) {
                Gauge.builder(
                                ConnectionMetrics.INTEGRATION_PROVIDER_REPAIR_OPEN,
                                this,
                                owner -> owner.open(kind, state))
                        .description("Provider resources whose removal or registration is unresolved")
                        .tag("kind", kind.path())
                        .tag("state", state.name().toLowerCase(Locale.ROOT))
                        .register(meters);
            }
            // An alert reads the increase, and a series that starts with its first failure has none.
            outcomes().forEach(outcome -> attempts(kind, outcome));
        }
    }

    /** The provider answered the attempt, or the attempt could not ask it. */
    void ended(IntegrationKind kind, Removal outcome) {
        attempts(kind, tag(outcome)).increment();
    }

    /** The provider did not say whether it has the registration. */
    void discoveryUnconfirmed(IntegrationKind kind) {
        attempts(kind, DISCOVERY_UNCONFIRMED).increment();
    }

    /** Hephaestus failed to process the attempt. */
    void failed(IntegrationKind kind) {
        attempts(kind, INTERNAL_ERROR).increment();
    }

    private static Stream<String> outcomes() {
        return Stream.concat(
                Stream.of(Removal.values()).map(ProviderResourceRepairMetrics::tag),
                Stream.of(DISCOVERY_UNCONFIRMED, INTERNAL_ERROR));
    }

    private static String tag(Removal outcome) {
        return outcome.name().toLowerCase(Locale.ROOT);
    }

    private Counter attempts(IntegrationKind kind, String outcome) {
        return meters.counter(
                ConnectionMetrics.INTEGRATION_PROVIDER_REPAIR_ATTEMPTS, "kind", kind.path(), "outcome", outcome);
    }

    private double open(IntegrationKind kind, ProviderResourceRepair.State state) {
        Map<String, Long> sample = samples.get("open", ignored -> {
            Map<String, Long> values = new HashMap<>();
            for (var count : repairs.countOpenByKindAndState())
                values.put(key(count.getKind(), count.getState()), count.getAmount());
            return values;
        });
        return sample.getOrDefault(key(kind, state), 0L).doubleValue();
    }

    private static String key(IntegrationKind kind, ProviderResourceRepair.State state) {
        return kind.name() + "/" + state.name();
    }
}
