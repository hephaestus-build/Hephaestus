package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.WorkspacePurgeAdmission;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import java.util.Comparator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The part of a purge that team workspaces and personal spaces share, in the caller's transaction. */
@Component
@RequiredArgsConstructor
class WorkspaceDataPurge {
    private final WorkspacePurgeAdmission sweepAdmission;
    private final List<WorkspacePurgeContributor> purgeContributors;
    private final MembershipRepository workspaceMembershipRepository;

    /** Runs every cleanup owner in its order, then removes the memberships, which the owners' rows may reference. */
    void delete(long workspaceId) {
        sweepAdmission.admitWorkspacePurge(workspaceId);
        purgeOrder(purgeContributors).forEach(contributor -> contributor.deleteWorkspaceData(workspaceId));
        workspaceMembershipRepository.deleteAllByWorkspaceId(workspaceId);
    }

    /**
     * The cleanup owners in the order that a purge runs them: by {@link WorkspacePurgeContributor#getOrder()}, and equal
     * values in their injected order.
     */
    static List<WorkspacePurgeContributor> purgeOrder(List<WorkspacePurgeContributor> contributors) {
        return contributors.stream()
                .sorted(Comparator.comparingInt(WorkspacePurgeContributor::getOrder))
                .toList();
    }
}
