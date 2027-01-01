package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredCollectionErasures;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.collection.OutlineCollectionAdminService;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentErasure;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erasure recovery erases a restored Outline collection again, as the admin's erase
 * ({@link OutlineCollectionAdminService#delete}) did. It
 * reads the repositories directly: the admin service exists only while Outline is turned on, and a restore can hold a
 * collection from a time when it was on.
 */
@Component
class OutlineCollectionRecoveryAdapter implements RestoredCollectionErasures {
    private final OutlineCollectionRepository collections;
    private final OutlineDocumentErasure documents;

    OutlineCollectionRecoveryAdapter(OutlineCollectionRepository collections, OutlineDocumentErasure documents) {
        this.collections = collections;
        this.documents = documents;
    }

    @Override
    @Transactional
    public boolean eraseAgain(long workspaceId, long connectionId, String collectionId) {
        // The registration before the documents, as the admin's erase takes them.
        collections.lockForRemoval(workspaceId, connectionId, collectionId);
        long erased = documents.eraseCollection(workspaceId, connectionId, collectionId);
        var registration =
                collections.findByWorkspaceIdAndConnectionIdAndCollectionId(workspaceId, connectionId, collectionId);
        registration.ifPresent(collections::delete);
        return erased > 0 || registration.isPresent();
    }
}
