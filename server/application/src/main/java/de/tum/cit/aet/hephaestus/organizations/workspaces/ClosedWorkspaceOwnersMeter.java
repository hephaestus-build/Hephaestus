package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountContactQuery;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.ClosedWorkspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.metrics.WorkspaceMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.platform.tenancy.PerOrganization;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.Tags;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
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

    /** A hash of what the log named last, so that it names a workspace once and not at each measurement. */
    private final PerOrganization<Integer> logged = new PerOrganization<>(List.of()::hashCode);

    ClosedWorkspaceOwnersMeter(
            WorkspaceRepository workspaces,
            MembershipRepository memberships,
            AccountContactQuery contacts,
            StoredGauges gauges) {
        this.workspaces = workspaces;
        this.memberships = memberships;
        this.contacts = contacts;
        gauges.rows(WorkspaceMetrics.WORKSPACE_CLOSED_OWNERS_UNREACHABLE, this::unreachable)
                .gauge(
                        WorkspaceMetrics.WORKSPACE_CLOSED_OWNERS_UNREACHABLE,
                        "Closed workspaces without an erasure date that no owner can be told about",
                        Tags.empty(),
                        List::size);
    }

    private List<Long> unreachable() {
        var ids = workspaces.findClosedUndecided().stream()
                .map(ClosedWorkspaces.Undecided::workspaceId)
                .filter(this::noOwnerReachable)
                .toList();
        if (!ids.isEmpty() && ids.hashCode() != logged.current())
            log.warn("Closed workspaces have no owner to tell: workspaceIds={}", ids);
        logged.set(ids.hashCode());
        return ids;
    }

    private boolean noOwnerReachable(long workspaceId) {
        return memberships.findOwnerAccountIds(workspaceId).stream()
                .allMatch(accountId ->
                        contacts.activeVerifiedPrimaryEmail(accountId).isEmpty());
    }
}
