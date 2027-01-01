package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountContactQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.contract.ClosedWorkspaces;
import de.tum.cit.aet.hephaestus.workspaces.metrics.WorkspaceMetrics;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Counts the closed workspaces that wait for an owner's decision while no owner can be told: none has an active account
 * with a verified email address. Such a workspace keeps its data and nobody knows, so an operator has to act. Every
 * replica measures the same rows.
 */
@Component
@ConditionalOnServerRole
@Profile("!specs & !cds-training")
@WorkspaceAgnostic("One count over all closed workspaces for an operator gauge, with no workspace content")
class ClosedWorkspaceOwnersMeter {

    private static final Logger log = LoggerFactory.getLogger(ClosedWorkspaceOwnersMeter.class);

    private final WorkspaceRepository workspaces;
    private final MembershipRepository memberships;
    private final AccountContactQuery contacts;

    /** NaN until the first measurement, so a start does not read as "every owner can be told". */
    private final AtomicReference<Double> unreachable = new AtomicReference<>(Double.NaN);

    /** What the log named last, so that it names a workspace once and not at each measurement. */
    private volatile List<Long> logged = List.of();

    ClosedWorkspaceOwnersMeter(
            WorkspaceRepository workspaces,
            MembershipRepository memberships,
            AccountContactQuery contacts,
            MeterRegistry meterRegistry) {
        this.workspaces = workspaces;
        this.memberships = memberships;
        this.contacts = contacts;
        Gauge.builder(WorkspaceMetrics.WORKSPACE_CLOSED_OWNERS_UNREACHABLE, unreachable, AtomicReference::get)
                .description("Closed workspaces without an erasure date that no owner can be told about")
                .register(meterRegistry);
    }

    @OrganizationJob
    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT1M")
    public void measure() {
        try {
            var ids = workspaces.findClosedUndecided().stream()
                    .map(ClosedWorkspaces.Undecided::workspaceId)
                    .filter(this::noOwnerReachable)
                    .toList();
            unreachable.set((double) ids.size());
            if (!ids.isEmpty() && !ids.equals(logged))
                log.warn("Closed workspaces have no owner to tell: workspaceIds={}", ids);
            logged = ids;
        } catch (RuntimeException e) {
            // Keep the last value: a database blip must not read as "every owner can be told".
            log.warn(
                    "Closed workspace owner measurement failed, keeping last value: errorType={}",
                    e.getClass().getName());
        }
    }

    private boolean noOwnerReachable(long workspaceId) {
        return memberships.findOwnerAccountIds(workspaceId).stream()
                .allMatch(accountId ->
                        contacts.activeVerifiedPrimaryEmail(accountId).isEmpty());
    }
}
