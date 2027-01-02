package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.lifecycle;

import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineMembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class OutlinePurgeContributor implements WorkspacePurgeContributor {

    static final int PURGE_ORDER = -200;

    private final OutlineDocumentRepository outlineDocumentRepository;
    private final OutlineCollectionRepository outlineCollectionRepository;
    private final OutlineMembershipRepository memberships;

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        // The registrations before the documents, as a mirror write shares one before it writes a document.
        outlineCollectionRepository.lockWorkspaceForRemoval(workspaceId);
        memberships.deleteWorkspace(workspaceId);
        outlineDocumentRepository.deleteByWorkspaceId(workspaceId);
        outlineCollectionRepository.deleteByWorkspaceId(workspaceId);
    }

    @Override
    public int getOrder() {
        return PURGE_ORDER;
    }
}
