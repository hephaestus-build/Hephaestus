package de.tum.cit.aet.hephaestus.reviews.workflows;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Deletes the Workflows of a purged workspace with their questions, in the purge's transaction and after its locks. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class WorkflowWorkspacePurgeContributor implements WorkspacePurgeContributor {
    private final WorkflowVersionRepository versions;
    private final Criteria criteria;
    private final OwnerScope owners;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteWorkspaceData(Long workspaceId) {
        owners.inWorkspaceJob(workspaceId, () -> {
            criteria.deleteAll(workspaceId);
            versions.deleteAll(workspaceId);
        });
    }

    /** After the Reviews step at -100, which deletes the answers, and before the Learning entries at -98. */
    @Override
    public int getOrder() {
        return -99;
    }
}
