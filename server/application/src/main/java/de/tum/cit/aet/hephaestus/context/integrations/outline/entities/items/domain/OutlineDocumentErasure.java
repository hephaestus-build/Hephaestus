package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemImports;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemErasure.Reason;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erases mirrored documents in the caller's transaction. While the connection stays, it has the other modules erase what
 * of theirs goes with the documents. It locks the rows first, then calls {@link ItemErasure}, then deletes exactly the
 * rows it locked. After the call it changes only rows it already holds, so the locks of the other modules come after
 * every document row. The Mentor holds the workspace's context fence exclusively, so the caller may then take later rows
 * of the lock order in its own order ({@code docs/contributor/transactions.mdx} § Lock in one order).
 */
@Component
public class OutlineDocumentErasure {
    private final OutlineDocumentRepository documents;
    private final ItemImports imports;
    private final List<ItemErasure> modules;
    private final OutlineActivityRepository activity;

    public OutlineDocumentErasure(
            OutlineDocumentRepository documents,
            List<ItemErasure> modules,
            OutlineActivityRepository activity,
            ItemImports imports) {
        this.imports = imports;
        this.activity = activity;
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
        documents
                .findAccess(workspaceId, id)
                .ifPresent(row -> tellModules(workspaceId, row.connectionId(), List.of(id), Reason.DELETED_AT_TOOL));
    }

    /** As {@link #deletedInOutline}, for every document of a collection. It also clears the rows. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void collectionDeletedInOutline(long workspaceId, long connectionId, String collectionId) {
        var ids = documents.tombstoneCollection(workspaceId, connectionId, collectionId);
        if (!ids.isEmpty()) tellModules(workspaceId, connectionId, ids, Reason.DELETED_AT_TOOL);
    }

    /** Erases one collection's documents and returns how many it deleted. */
    @Transactional(propagation = Propagation.MANDATORY)
    public long eraseCollection(long workspaceId, long connectionId, String collectionId) {
        var lockedIds = documents.lockIdsOfCollection(workspaceId, connectionId, collectionId);
        if (lockedIds.isEmpty()) return 0;
        tellModules(workspaceId, connectionId, lockedIds, Reason.REMOVED_HERE);
        // The item foreign key removed live documents. Deletion barriers have no item.
        delete(workspaceId, lockedIds);
        return lockedIds.size();
    }

    /** Locks the connection's documents, for a caller that takes the context fence before it erases them. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockConnection(long workspaceId, long connectionId) {
        documents.lockIdsOfConnection(workspaceId, connectionId);
    }

    /**
     * Erases the documents of a connection that ends or ended, and returns how many it deleted. The other modules erased
     * what they derived from them before, each as an owner of derived rows ({@code ConnectionDataErasure}).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public long eraseConnection(long workspaceId, long connectionId) {
        var lockedIds = documents.lockIdsOfConnection(workspaceId, connectionId);
        if (lockedIds.isEmpty()) return 0;
        var source = new WorkspaceConnectionRef(IntegrationKind.OUTLINE, workspaceId, null, connectionId);
        var selected = documents.itemIds(workspaceId, connectionId, lockedIds.toArray(Long[]::new));
        long count = delete(workspaceId, lockedIds);
        selected.forEach(id -> imports.withdraw(source, id));
        return count;
    }

    private long delete(long workspaceId, List<Long> lockedIds) {
        return documents.deleteByIds(workspaceId, lockedIds.toArray(Long[]::new));
    }

    private void tellModules(long workspaceId, long connectionId, List<Long> ids, Reason reason) {
        if (reason == Reason.DELETED_AT_TOOL) activity.withdraw(workspaceId, connectionId, ids);
        var source = new WorkspaceConnectionRef(IntegrationKind.OUTLINE, workspaceId, null, connectionId);
        var keys = ids.toArray(Long[]::new);
        var selected = documents.itemIds(workspaceId, connectionId, keys);
        modules.forEach(module -> module.eraseDocuments(source, selected, reason));
        if (reason == Reason.DELETED_AT_TOOL) documents.detachDeleted(workspaceId, connectionId, keys);
        selected.forEach(id -> imports.withdraw(source, id));
    }
}
