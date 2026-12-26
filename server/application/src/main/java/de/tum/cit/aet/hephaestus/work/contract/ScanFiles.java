package de.tum.cit.aet.hephaestus.work.contract;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/** File inventory checks for one repository scan in the caller's transaction. */
public interface ScanFiles {
    /** Locks live files created before the cut-off, in id order, until the caller's transaction ends. */
    List<Long> lockPreviousFiles(long workspaceId, long parentId, Instant before);

    long countSelectedFiles(long workspaceId, long parentId, Set<Long> itemIds);
}
