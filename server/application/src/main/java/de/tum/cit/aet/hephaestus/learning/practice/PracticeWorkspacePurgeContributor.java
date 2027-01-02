package de.tum.cit.aet.hephaestus.learning.practice;

import de.tum.cit.aet.hephaestus.learning.material.LearningEntryRepository;
import de.tum.cit.aet.hephaestus.learning.version.Criteria;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deletes the workspace's practices right after Reviews deleted every review, result and setup that pins them, in the
 * purge's transaction and after its locks.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class PracticeWorkspacePurgeContributor implements WorkspacePurgeContributor {
    private final PracticeVersionRepository versions;
    private final PracticePurgeRepository practices;
    private final PracticeGroupRepository groups;
    private final LearningEntryRepository entries;
    private final Criteria criteria;
    private final OwnerScope owners;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteWorkspaceData(Long workspaceId) {
        owners.inWorkspaceJob(workspaceId, () -> delete(workspaceId));
    }

    // A practice names its current version and each version names its practice. The database checks the practice's
    // side (sfk_practice_current_version) at commit, so the versions can go first.
    private void delete(long workspaceId) {
        // A criterion names the practice version that it rests on.
        criteria.deleteAll(workspaceId);
        versions.deleteAllByWorkspaceId(workspaceId);
        practices.deleteAllByWorkspaceId(workspaceId);
        practices.deleteWorkflowsByWorkspaceId(workspaceId);
        groups.deleteAllByWorkspaceId(workspaceId);
        entries.deleteAll(workspaceId);
    }

    /** Right after the Reviews step at -100. */
    @Override
    public int getOrder() {
        return -99;
    }
}
