package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeContributor;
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
