package de.tum.cit.aet.hephaestus.operations.settings;

import de.tum.cit.aet.hephaestus.connections.provider.ProviderChangesQuery;
import de.tum.cit.aet.hephaestus.operations.metrics.OperationsMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/** Shows a stop that waits for an instance admin. A failed read is NaN: the server cannot tell, and sends nothing. */
@Component
@ConditionalOnServerRole
class ProviderChangesMetrics {
    ProviderChangesMetrics(ProviderChangesQuery providerChanges, MeterRegistry meters) {
        Gauge.builder(
                        OperationsMetrics.PROVIDER_CHANGES_STOPPED,
                        providerChanges,
                        query -> query.providerChangesAllowed() ? 0 : 1)
                .description("1 while Hephaestus changes nothing at a provider, because its database belongs to another"
                        + " public address or changes are held")
                .register(meters);
    }
}
