package de.tum.cit.aet.hephaestus.testconfig;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.List;

public final class GaugeFixtures {
    private GaugeFixtures() {}

    /** Gauges that a test reads itself with {@link StoredGauges#sample}. */
    public static StoredGauges stored(MeterRegistry meters, OrganizationContext... organizations) {
        return new StoredGauges(meters, Clock.systemUTC(), organizations(organizations));
    }

    public static OrganizationJobs organizations(OrganizationContext... entries) {
        var jobs = mock(OrganizationJobs.class);
        var organizations = entries.length == 0
                ? List.of(OrganizationContext.current().orElseGet(() -> new OrganizationContext(1, "first.test", true)))
                : List.of(entries);
        lenient().when(jobs.active()).thenReturn(organizations);
        lenient()
                .when(jobs.active(anyString()))
                .thenAnswer(call -> organizations.stream()
                        .filter(organization -> organization.host().equals(call.getArgument(0)))
                        .findFirst());
        lenient().when(jobs.all()).thenReturn(organizations);
        return jobs;
    }
}
