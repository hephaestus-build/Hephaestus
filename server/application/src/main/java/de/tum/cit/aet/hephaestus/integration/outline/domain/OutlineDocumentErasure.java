package de.tum.cit.aet.hephaestus.integration.outline.domain;

import de.tum.cit.aet.hephaestus.core.event.OutlineDocumentsErasedEvent;
import java.util.List;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erases mirrored documents and what Hephaestus wrote from them, in the caller's transaction. It locks the rows first,
 * then publishes {@link OutlineDocumentsErasedEvent}, then deletes exactly the rows it locked. After the publish it
 * changes only rows it already holds, so the listeners' locks come after every document row. A listener holds the
 * workspace's context fence exclusively, so the caller may then take later rows of the lock order in its own order
 * ({@code docs/contributor/transactions.mdx} § Lock in one order).
 */
@Component
public class OutlineDocumentErasure {
    private final OutlineDocumentRepository documents;
    private final ApplicationEventPublisher events;

    public OutlineDocumentErasure(OutlineDocumentRepository documents, ApplicationEventPublisher events) {
        this.documents = documents;
        this.events = events;
    }

    /** Erases one collection's documents and returns how many it deleted. */
    @Transactional(propagation = Propagation.MANDATORY)
    public long eraseCollection(long workspaceId, long connectionId, String collectionId) {
        return erase(workspaceId, documents.lockIdsOfCollection(workspaceId, connectionId, collectionId));
    }

    /**
     * Locks the workspace's documents and publishes their erasure, for a caller that erases more before it deletes them
     * ({@link #delete}). It returns the ids.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Long> lockAndAnnounceWorkspace(long workspaceId) {
        List<Long> locked = documents.lockIdsOfWorkspace(workspaceId);
        announce(workspaceId, locked);
        return locked;
    }

    /** Locks the workspace's documents and returns their ids, for a workspace purge, which publishes nothing. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Long> lockWorkspace(long workspaceId) {
        return documents.lockIdsOfWorkspace(workspaceId);
    }

    /** Deletes these documents, which the caller locked, and returns how many it deleted. */
    @Transactional(propagation = Propagation.MANDATORY)
    public long delete(long workspaceId, List<Long> lockedIds) {
        return deleteLocked(workspaceId, lockedIds);
    }

    private long erase(long workspaceId, List<Long> lockedIds) {
        announce(workspaceId, lockedIds);
        return deleteLocked(workspaceId, lockedIds);
    }

    private long deleteLocked(long workspaceId, List<Long> lockedIds) {
        return lockedIds.isEmpty() ? 0 : documents.deleteByIds(workspaceId, lockedIds.toArray(Long[]::new));
    }

    // Published after the rows are held: the listeners take the context fence and the conversation rows after them.
    private void announce(long workspaceId, List<Long> lockedIds) {
        if (!lockedIds.isEmpty()) events.publishEvent(new OutlineDocumentsErasedEvent(workspaceId, lockedIds));
    }
}
