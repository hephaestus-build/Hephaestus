package de.tum.cit.aet.hephaestus.work.outline.domain;

import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.work.spi.ItemErasure.Reason;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erases mirrored documents in the caller's transaction, and has the other modules erase what of theirs goes with them.
 * It locks the rows first, then calls {@link ItemErasure}, then deletes exactly the rows it locked. After the call it
 * changes only rows it already holds, so the locks of the other modules come after every document row. The Mentor holds
 * the workspace's context fence exclusively, so the caller may then take later rows of the lock order in its own order
 * ({@code docs/contributor/transactions.mdx} § Lock in one order). A workspace purge ends the workspace's connections
 * first, so it erases the documents on the way of a disconnect.
 */
@Component
public class OutlineDocumentErasure {
    private final OutlineDocumentRepository documents;
    private final List<ItemErasure> modules;

    public OutlineDocumentErasure(OutlineDocumentRepository documents, List<ItemErasure> modules) {
        this.documents = documents;
        this.modules = modules;
    }

    /**
     * Erases the Mentor's answers that read a document which Outline no longer lists. The results of the document's
     * reviews and their feedback stay. The caller holds the row and keeps it as a tombstone, which a later sync can
     * take back (ADR 0094).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deletedInOutline(long workspaceId, long id) {
        tellModules(workspaceId, List.of(id), Reason.DELETED_AT_TOOL);
    }

    /** Erases one collection's documents and returns how many it deleted. */
    @Transactional(propagation = Propagation.MANDATORY)
    public long eraseCollection(long workspaceId, long connectionId, String collectionId) {
        return erase(workspaceId, documents.lockIdsOfCollection(workspaceId, connectionId, collectionId));
    }

    /** Locks the workspace's documents, for a caller that takes the context fence before it erases them. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockWorkspace(long workspaceId) {
        documents.lockIdsOfWorkspace(workspaceId);
    }

    /** Erases the workspace's documents and returns how many it deleted. */
    @Transactional(propagation = Propagation.MANDATORY)
    public long eraseWorkspace(long workspaceId) {
        return erase(workspaceId, documents.lockIdsOfWorkspace(workspaceId));
    }

    private long erase(long workspaceId, List<Long> lockedIds) {
        if (lockedIds.isEmpty()) return 0;
        tellModules(workspaceId, lockedIds, Reason.REMOVED_HERE);
        return documents.deleteByIds(workspaceId, lockedIds.toArray(Long[]::new));
    }

    private void tellModules(long workspaceId, List<Long> ids, Reason reason) {
        modules.forEach(module -> module.erase(workspaceId, DocumentEvents.DOCUMENT, ids, reason));
    }
}
