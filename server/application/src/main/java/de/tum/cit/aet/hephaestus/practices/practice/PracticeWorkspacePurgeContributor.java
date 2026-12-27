package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeContributor;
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
class PracticeWorkspacePurgeContributor implements WorkspacePurgeContributor {
    private final PracticeVersionRepository versions;
    private final PracticePurgeRepository practices;
    private final PracticeGroupRepository groups;

    // A practice names its current version and each version names its practice. The database checks the practice's
    // side (sfk_practice_current_version) at commit, so the versions can go first.
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteWorkspaceData(Long workspaceId) {
        versions.deleteAllByWorkspaceId(workspaceId);
        practices.deleteAllByWorkspaceId(workspaceId);
        practices.deleteWorkflowsByWorkspaceId(workspaceId);
        groups.deleteAllByWorkspaceId(workspaceId);
        practices.deleteRepositorySettingByWorkspaceId(workspaceId);
    }

    /** Right after the Reviews step at -100. */
    @Override
    public int getOrder() {
        return -99;
    }
}
