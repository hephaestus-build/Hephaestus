package de.tum.cit.aet.hephaestus.testconfig;

import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.util.List;

public final class GaugeFixtures {
    private GaugeFixtures() {}

    public static OrganizationJobs organizations(OrganizationContext... entries) {
        var jobs = mock(OrganizationJobs.class);
        lenient()
                .when(jobs.active())
                .thenReturn(
                        entries.length == 0
                                ? List.of(OrganizationContext.current()
                                        .orElseGet(() -> new OrganizationContext(1, "first.test", true)))
                                : List.of(entries));
        return jobs;
    }
}
