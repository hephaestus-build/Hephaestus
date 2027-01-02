package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.metrics.PracticeMetrics;
import io.micrometer.core.instrument.Tags;
import jakarta.annotation.PostConstruct;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class RunProgressGauge {
    private final StoredGauges gauges;
    private final RunStatistics statistics;
    private final Workspaces workspaces;
    private final Clock clock;

    @PostConstruct
    void register() {
        gauges.oldest(PracticeMetrics.REVIEW_RUN_AGE, this::oldestSeconds)
                .gauge(
                        PracticeMetrics.REVIEW_RUN_AGE,
                        "Seconds since the last progress or the expected wake of an active run",
                        Tags.empty(),
                        Long::doubleValue);
    }

    private long oldestSeconds() {
        var now = clock.instant();
        return workspaces.idsOfOrganization().stream()
                .flatMap(workspace ->
                        OrganizationJobs.workspace(workspace).call(() -> statistics.activeRuns(workspace)).stream())
                .mapToLong(row -> RunStatistics.ageSeconds(row, now))
                .max()
                .orElse(0);
    }
}
