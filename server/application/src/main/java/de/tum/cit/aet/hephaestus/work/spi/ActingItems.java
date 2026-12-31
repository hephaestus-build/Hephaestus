package de.tum.cit.aet.hephaestus.work.spi;

import java.util.Map;
import java.util.Optional;

/**
 * Which import of a work item reviews and writes. Each connection imports its own item, so two connections of a
 * workspace that reach the same repository hold the same work twice. One of them acts: the one that an admin chose, or
 * else the active connection that was made first.
 */
public interface ActingItems {
    /**
     * The item to review for this work: the item itself, or the item of the connection that acts instead. Empty when
     * that connection has not imported the work.
     */
    Optional<Long> of(long workspaceId, long itemId);

    /** For each repository item whose connection does not act, the repository item of the connection that does. */
    Map<Long, Long> replacedRepositories(long workspaceId);
}
