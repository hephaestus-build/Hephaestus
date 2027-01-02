package de.tum.cit.aet.hephaestus.learning.entry;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Deletes the workspace's entries. Their links, versions and drafts go with them. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class LearningWorkspacePurgeContributor implements WorkspacePurgeContributor {
    private final LearningEntryRepository entries;
    private final OwnerScope owners;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteWorkspaceData(Long workspaceId) {
        owners.inWorkspaceJob(workspaceId, () -> entries.deleteAll(workspaceId));
    }

    /** With the practices at -99, after the Reviews step at -100. */
    @Override
    public int getOrder() {
        return -98;
    }
}
