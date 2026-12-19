package de.tum.cit.aet.hephaestus.work.integration.submission.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integration.submission.TeamProjectWorkEndRepository;
import de.tum.cit.aet.hephaestus.work.integration.submission.TeamWorkRetentionRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Deletes a purged workspace's default project end and its team projects' work ends. A soft purge keeps the workspace row, so
 * its key cascade does not fire.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamWorkRetentionPurgeAdapter implements WorkspacePurgeContributor {

    private final TeamWorkRetentionRepository retention;
    private final TeamProjectWorkEndRepository projectEnds;

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        projectEnds.deleteOfWorkspace(workspaceId);
        retention.delete(workspaceId);
    }
}
