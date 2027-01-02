package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.organizations.workspaces.metrics.WorkspaceMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.Tags;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Measures how long the promised erasure of a workspace that has waited longest is overdue: from the erasure date of a
 * closed workspace, or from the time when an owner deleted a workspace. {@link ClosedWorkspaceErasureJob} keeps
 * a closed workspace and {@link WorkspaceDeletionJob} a deleted one while its erasure fails. Every replica measures, so the gauge does not depend on which replica erases.
 */
@Component
@ConditionalOnServerRole
@Profile("!specs & !cds-training")
@WorkspaceAgnostic(
        "One earliest erasure date over all closed or deleted workspaces for an operator gauge, with no workspace content")
public class WorkspaceErasureOverdueMeter {

    private final WorkspaceRepository workspaces;

    WorkspaceErasureOverdueMeter(WorkspaceRepository workspaces, StoredGauges gauges, OrganizationJobs organizations) {
        this.workspaces = workspaces;
        // A suspended organization keeps its erasure dates.
        gauges.read(
                        WorkspaceMetrics.WORKSPACE_ERASURE_OVERDUE,
                        () -> organizations.all().stream()
                                .flatMap(organization -> organization.bind().call(this::passed).stream())
                                .mapToLong(Long::longValue)
                                .max())
                .gauge(
                        WorkspaceMetrics.WORKSPACE_ERASURE_OVERDUE,
                        "How long the promised erasure of a workspace that has waited longest is overdue",
                        Tags.empty(),
                        // No value when none is overdue.
                        longest -> longest.isPresent() ? longest.getAsLong() : Double.NaN);
    }

    /** The seconds since each passed erasure date or deletion request. */
    private List<Long> passed() {
        Instant now = Instant.now();
        return Stream.of(workspaces.findEarliestErasureDate(), workspaces.findEarliestDeletionRequest())
                .flatMap(Optional::stream)
                .filter(due -> !due.isAfter(now))
                .map(due -> Duration.between(due, now).toSeconds())
                .toList();
    }
}
