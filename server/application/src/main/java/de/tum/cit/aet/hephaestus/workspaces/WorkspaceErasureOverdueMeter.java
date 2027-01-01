package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.metrics.WorkspaceMetrics;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Measures how long the promised erasure of a workspace that has waited longest is overdue: from the erasure date of a
 * closed workspace, or from the time when an owner deleted a workspace. The provider's daily erasure keeps a closed
 * workspace while it cannot confirm that the app is gone, and {@link WorkspaceDeletionJob} keeps a deleted one while its
 * deletion fails. Every replica measures, so the gauge does not depend on which replica erases.
 */
@Component
@ConditionalOnServerRole
@Profile("!specs & !cds-training")
@WorkspaceAgnostic(
        "One earliest erasure date over all closed or deleted workspaces for an operator gauge, with no workspace content")
public class WorkspaceErasureOverdueMeter {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceErasureOverdueMeter.class);

    private final WorkspaceRepository workspaces;

    /** Seconds past the earliest passed erasure date or deletion; NaN when there is none. */
    private final AtomicReference<Double> overdueSeconds = new AtomicReference<>(Double.NaN);

    public WorkspaceErasureOverdueMeter(WorkspaceRepository workspaces, MeterRegistry meterRegistry) {
        this.workspaces = workspaces;
        Gauge.builder(WorkspaceMetrics.WORKSPACE_ERASURE_OVERDUE, overdueSeconds, AtomicReference::get)
                .description("How long the promised erasure of a workspace that has waited longest is overdue")
                .baseUnit("seconds")
                .register(meterRegistry);
    }

    @OrganizationJob(OrganizationJob.Scope.INCLUDING_SUSPENDED)
    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT1M")
    public void measure() {
        Instant now = Instant.now();
        try {
            overdueSeconds.set(Stream.of(workspaces.findEarliestErasureDate(), workspaces.findEarliestDeletionRequest())
                    .flatMap(Optional::stream)
                    .filter(due -> !due.isAfter(now))
                    .min(Comparator.naturalOrder())
                    .map(due -> (double) Duration.between(due, now).toSeconds())
                    .orElse(Double.NaN));
        } catch (RuntimeException e) {
            // Keep the last value: a database blip must not read as "no erasure is overdue".
            log.warn(
                    "Workspace erasure measurement failed, keeping last value: errorType={}",
                    e.getClass().getName());
        }
    }
}
