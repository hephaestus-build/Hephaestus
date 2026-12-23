package de.tum.cit.aet.hephaestus.connections.cleanup;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperationRepository.OpenCount;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionMetricNames;
import de.tum.cit.aet.hephaestus.connections.connection.StoredGauges;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Removal;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import java.util.Locale;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/** Counts the provider resources whose removal or registration is open, and the attempts. The labels name no resource. */
@Component
@ConditionalOnServerRole
public final class ProviderResourceCleanupMetrics {
    private static final String DISCOVERY_UNCONFIRMED = "discovery_unconfirmed";
    private static final String INTERNAL_ERROR = "internal_error";

    private final MeterRegistry meters;

    public ProviderResourceCleanupMetrics(
            ProviderResourceOperationRepository operations, StoredGauges gauges, MeterRegistry meters) {
        this.meters = meters;
        var read = gauges.read(
                ConnectionMetricNames.INTEGRATION_PROVIDER_RESOURCE_CLEANUP_OPEN, operations::countOpenByKindAndState);
        for (IntegrationKind kind : IntegrationKind.values()) {
            for (ProviderResourceOperation.State state : ProviderResourceOperation.State.values()) {
                read.gauge(
                        ConnectionMetricNames.INTEGRATION_PROVIDER_RESOURCE_CLEANUP_OPEN,
                        "Provider resources whose removal or registration is unresolved",
                        Tags.of(
                                "kind", kind.path(),
                                "state", state.name().toLowerCase(Locale.ROOT)),
                        counts -> counts.stream()
                                .filter(count -> count.getKind() == kind && count.getState() == state)
                                .mapToLong(OpenCount::getAmount)
                                .sum());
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
                Stream.of(Removal.values()).map(ProviderResourceCleanupMetrics::tag),
                Stream.of(DISCOVERY_UNCONFIRMED, INTERNAL_ERROR));
    }

    private static String tag(Removal outcome) {
        return outcome.name().toLowerCase(Locale.ROOT);
    }

    private Counter attempts(IntegrationKind kind, String outcome) {
        return meters.counter(
                ConnectionMetricNames.INTEGRATION_PROVIDER_RESOURCE_CLEANUP_ATTEMPTS,
                "kind",
                kind.path(),
                "outcome",
                outcome);
    }
}
