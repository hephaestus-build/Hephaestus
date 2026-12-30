package de.tum.cit.aet.hephaestus.work.itemevent;

import de.tum.cit.aet.hephaestus.work.contract.ScmMirrorErasedEvent;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erases the evidence that events copied from a connection's mirror. Reviews can still refer to the events.
 * A workspace purge deletes reviews first. This step deletes the events, then the items and their review occasions.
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

    // Record erasure before the index retires repository items and marks their evidence as removed.
    @EventListener
    @Order(0)
    @Transactional
    public void onScmMirrorErased(ScmMirrorErasedEvent event) {
        repository.forgetScmEvidence(event.workspaceId(), event.connectionId(), ItemEventInput.ERASED);
    }
}
