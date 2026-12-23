package de.tum.cit.aet.hephaestus.work.outline.domain;

import de.tum.cit.aet.hephaestus.workspaces.event.OutlineDocumentsErasedEvent;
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
        // Published after the rows are held: the listeners take the context fence and the conversation rows after them.
        events.publishEvent(new OutlineDocumentsErasedEvent(workspaceId, lockedIds, true));
        return documents.deleteByIds(workspaceId, lockedIds.toArray(Long[]::new));
    }
}
