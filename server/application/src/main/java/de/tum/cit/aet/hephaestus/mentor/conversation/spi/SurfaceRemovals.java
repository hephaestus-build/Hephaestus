package de.tum.cit.aet.hephaestus.mentor.conversation.spi;

import java.time.Instant;
import java.util.Optional;

/** The removal of a tool where a person can also talk to Hephaestus. The adapter of the tool answers. */
public interface SurfaceRemovals {
    /**
     * When the tool was removed from the workspace, while its data is still stored. Until the erasure or a reconnect, no
     * turn reads an entry from that tool, or an answer from before the removal, which can repeat one. Empty while no
     * such data waits.
     */
    Optional<Instant> removedAt(long workspaceId);
}
