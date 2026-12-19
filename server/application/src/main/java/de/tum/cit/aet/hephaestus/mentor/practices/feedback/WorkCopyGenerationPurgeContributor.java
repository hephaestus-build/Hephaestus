package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class WorkCopyGenerationPurgeContributor implements WorkspacePurgeContributor {
    private final WorkCopyGenerationRepository generations;

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        generations.deleteAllByWorkspaceId(workspaceId);
    }
}
