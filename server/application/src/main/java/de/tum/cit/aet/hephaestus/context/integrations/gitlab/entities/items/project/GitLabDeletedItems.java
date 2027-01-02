package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project;

import java.util.Collection;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Remembers which issues, merge requests and notes GitLab deleted. GitLab can deliver an event of one again after its
 * deletion, and a sync can have read it before. Both ask here before they store one.
 */
@Component
public class GitLabDeletedItems {
    private final GitLabDeletedItemRepository deletions;

    GitLabDeletedItems(GitLabDeletedItemRepository deletions) {
        this.deletions = deletions;
    }

    /**
     * Whether GitLab deleted the item. A deletion of the item waits until the caller's transaction ends, so it also
     * removes the row that the caller stores. Call it before any lock on the item's row.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean contains(long projectId, GitLabDeletedItem.Kind kind, long nativeId) {
        // Two statements: the second takes its snapshot after a deletion that held the lock has committed.
        deletions.lockToStore(projectId, kind.name(), nativeId);
        return deletions.existsById(new GitLabDeletedItem.Key(projectId, kind, nativeId));
    }

    /** Records the deletion, also of an item that has no row yet. Call it before the rows are deleted. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void add(long projectId, GitLabDeletedItem.Kind kind, Collection<Long> nativeIds) {
        for (long nativeId : nativeIds.stream().sorted().toList()) {
            deletions.lockToDelete(projectId, kind.name(), nativeId);
            deletions.insert(projectId, kind.name(), nativeId);
        }
    }
}
