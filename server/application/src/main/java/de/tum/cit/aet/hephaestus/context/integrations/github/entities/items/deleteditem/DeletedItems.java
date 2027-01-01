package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.deleteditem;

import java.util.Collection;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Remembers which issues, merge requests and comments a provider deleted. A provider can deliver an event of one again
 * after its deletion, and a sync can have read it before. Both ask here before they store one.
 */
@Component
public class DeletedItems {

    private final DeletedItemRepository deletions;

    DeletedItems(DeletedItemRepository deletions) {
        this.deletions = deletions;
    }

    /**
     * Whether the provider deleted the item. A deletion of the item waits until the caller's transaction ends, so
     * it also removes the row that the caller stores. Call it before any lock on the item's row.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean contains(long repositoryId, DeletedItemKind kind, long nativeId) {
        // Two statements: the second takes its snapshot after a deletion that held the lock has committed.
        deletions.lockToStore(repositoryId, kind.name(), nativeId);
        return deletions.count(repositoryId, kind.name(), nativeId) > 0;
    }

    /** Records the deletion, also of an item that has no row yet. Call it before the rows are deleted. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void add(long repositoryId, DeletedItemKind kind, Collection<Long> nativeIds) {
        for (long nativeId : nativeIds.stream().sorted().toList()) {
            deletions.lockToDelete(repositoryId, kind.name(), nativeId);
            deletions.insert(repositoryId, kind.name(), nativeId);
        }
    }
}
