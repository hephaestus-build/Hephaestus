package de.tum.cit.aet.hephaestus.work.integration.core.itemevent;

import de.tum.cit.aet.hephaestus.core.event.ScmMirrorErasedEvent;
import de.tum.cit.aet.hephaestus.work.integration.core.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Removes retained occasion evidence with the content it copied. When a connection's mirror is erased, the occasions
 * stay with only the statement that their evidence was erased, because reviews reference them. A workspace purge deletes
 * the reviews first ({@code PracticesWorkspacePurgeAdapter}), then the occasions and the items go here.
 */
@Component
@RequiredArgsConstructor
public class ItemEventEvidenceErasure implements WorkspacePurgeContributor {
    private final ItemEventRepository repository;
    private final ItemRepository items;

    @Override
    @Transactional
    public void deleteWorkspaceData(Long workspaceId) {
        repository.deleteAllByWorkspaceId(workspaceId);
        items.deleteAllByWorkspaceId(workspaceId);
    }

    @EventListener
    @Transactional
    public void onScmMirrorErased(ScmMirrorErasedEvent event) {
        repository.forgetWorkspaceEvidence(event.workspaceId(), "scm.%", ItemEventInput.ERASED);
    }
}
