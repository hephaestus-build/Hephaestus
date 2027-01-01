package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReadersRead;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.RepositoryReads;
import java.time.Instant;
import java.util.List;

/** The part of {@link ToolSyncTargets} that proves who reads a repository. */
interface ToolReaderProofs {
    /** Takes the generation of this monitor's proof and the database time, before the tool is asked. */
    RepositoryReads capture(long workspaceId, long serverId, long connectionId, long syncTargetId);

    /** The tool does not show the repository to the connection of this read. */
    void recordLoss(ReadersRead read);

    /** Whether no complete listing since {@code renewBefore} proves the readers. */
    boolean listingDue(long workspaceId, long syncTargetId, Instant renewBefore);

    /**
     * Applies the answer of one listing.
     *
     * @param outcome {@code LISTED}, or why the listing stopped or cannot be made
     * @param readerNativeIds every reader that may be stored, by the tool's own id
     * @return whether the answer applied: a listing applies only if no other answer applied since its read began
     */
    boolean storeReaders(ReadersRead read, String outcome, List<Long> readerNativeIds);
}
