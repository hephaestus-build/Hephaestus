package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.Optional;

/**
 * Erases what Hephaestus made from the work of repositories that an admin removes: the Checks, the Findings, their
 * feedback, and the answers in conversations. Work that another connection of the workspace still reads stays, and so
 * does the work of each other workspace.
 *
 * <p>The caller holds the removal lock of the repositories and the context fence of the workspace, and it unindexes the
 * work afterwards, in the same transaction.
 */
public interface RemovedRepositoryWork {
    /**
     * @return the end of the looks that this ends, which a restore repeats with {@link #eraseAgain}, or empty when
     *     there is no such work
     */
    Optional<Instant> erase(long workspaceId, long connectionId, Collection<Long> repositoryIds);

    void eraseAgain(long workspaceId, long connectionId, Collection<Long> repositoryIds, Instant through);
}
