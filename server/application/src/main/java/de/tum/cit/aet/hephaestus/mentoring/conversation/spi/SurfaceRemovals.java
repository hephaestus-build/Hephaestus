package de.tum.cit.aet.hephaestus.mentoring.conversation.spi;

import java.time.Instant;
import java.util.Optional;

/** The removal of a tool where a person can also talk to Hephaestus. The adapter of the tool answers. */
public interface SurfaceRemovals {
    /**
     * When the tool was removed from the workspace, or began to refuse access, while its data is still stored. Until the
     * erasure or until the tool gives access again, no
     * turn reads an entry from that tool, or an answer from before the removal, which can repeat one. Empty while no
     * such data waits.
     */
    Optional<Instant> removedAt(long workspaceId);
}
