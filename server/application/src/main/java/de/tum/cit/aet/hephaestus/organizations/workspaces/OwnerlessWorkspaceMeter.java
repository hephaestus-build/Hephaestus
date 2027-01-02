package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.organizations.workspaces.metrics.WorkspaceMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.Tags;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Counts the workspaces that no active account owns, so an operator learns of one without opening the admin list. An
 * account deletion, an erasure and a block each can remove the last active owner, and none of them waits for ownership.
 * The count reads the state, so no path that ends an ownership has to report it. Every replica measures.
 *
 * <p>A closed workspace is not in the count. It takes no new members, so it can have nobody to appoint, and then no action
 * in Hephaestus would clear the alert. The admin list marks it.
 */
@Component
@ConditionalOnServerRole
@Profile("!specs & !cds-training")
@WorkspaceAgnostic("One count over all team workspaces for an operator gauge, with no workspace content")
class OwnerlessWorkspaceMeter {

    OwnerlessWorkspaceMeter(WorkspaceQueryService workspaces, StoredGauges gauges) {
        gauges.rows(WorkspaceMetrics.WORKSPACE_OWNERLESS, () -> List.of(workspaces.countWithoutActiveOwner()))
                .gauge(
                        WorkspaceMetrics.WORKSPACE_OWNERLESS,
                        "Team workspaces, closed ones left out, that no active account owns",
                        Tags.empty(),
                        counts -> counts.stream().mapToLong(Number::longValue).sum());
    }
}
