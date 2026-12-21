package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.PracticeGroupRepository;
import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.repository.PracticeRepositorySettingRepository;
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
    private final PracticeRepository practices;
    private final PracticeGroupRepository groups;
    private final PracticeRepositorySettingRepository repositorySettings;

    // A practice names its current version and each version names its practice. The database checks the practice's
    // side (sfk_practice_current_version) at commit, so the versions can go first.
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteWorkspaceData(Long workspaceId) {
        versions.deleteAllByWorkspaceId(workspaceId);
        practices.deleteAllByWorkspaceId(workspaceId);
        groups.deleteAllByWorkspaceId(workspaceId);
        repositorySettings.deleteAllByWorkspaceId(workspaceId);
    }

    /** Right after the Reviews step at -100. */
    @Override
    public int getOrder() {
        return -99;
    }
}
