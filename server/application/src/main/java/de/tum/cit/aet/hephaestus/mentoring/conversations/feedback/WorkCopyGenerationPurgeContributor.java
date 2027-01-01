package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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
