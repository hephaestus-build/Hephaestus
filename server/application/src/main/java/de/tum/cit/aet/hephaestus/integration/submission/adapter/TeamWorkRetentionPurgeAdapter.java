package de.tum.cit.aet.hephaestus.integration.submission.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.submission.TeamWorkRetentionRepository;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Deletes a purged workspace's default project end. A soft purge keeps the workspace row, so its key cascade does not
 * fire.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamWorkRetentionPurgeAdapter implements WorkspacePurgeContributor {

    private final TeamWorkRetentionRepository retention;

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        retention.delete(workspaceId);
    }
}
