package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import java.util.Collection;
import java.util.UUID;

/** Share locks on the results that a write of another module rests on. */
public interface ResultHolds {
    /**
     * Locks the team's results among {@code resultIds}, and those of the problems among {@code problemIds}, in id order,
     * until the caller's transaction ends. A deletion or an end of one waits for that end, or came first. Another team's
     * result stays unlocked. Requires a transaction.
     */
    void holdInIdOrder(long workspaceId, UUID teamId, Collection<UUID> resultIds, Collection<UUID> problemIds);

    /**
     * Share-locks the team's submitted versions among {@code versionIds} in id order, then holds the results as {@link
     * #holdInIdOrder} does: the order in which the team guidance writer needs its sources held. Requires a transaction.
     */
    void holdWithVersions(
            long workspaceId,
            UUID teamId,
            Collection<UUID> versionIds,
            Collection<UUID> resultIds,
            Collection<UUID> problemIds);
}
