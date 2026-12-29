package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ReviewScanStore {
    /** The oldest active scans of all workspaces, by identity: one that cannot be read must not hide the others. */
    List<ActiveScan> active(int limit);

    record ActiveScan(long workspaceId, UUID reviewId) {}

    /**
     * Requires the caller's transaction; holds the tenant-scoped review lock. A scan that another engine build started
     * ends here, so the caller gets it terminal and adds nothing to it.
     */
    ScanExecutionSnapshot lock(long workspaceId, UUID reviewId);

    List<ReviewAssignmentSnapshot> pending(long workspaceId, UUID reviewId, int limit);

    void inventory(long workspaceId, UUID reviewId, List<Long> presentItemIds, boolean complete);

    void exclusions(long workspaceId, UUID reviewId, List<ScanExcludedItem> exclusions);

    void list(long workspaceId, UUID reviewId, long practiceId, List<ScanListedItem> members, boolean complete);

    Optional<UUID> reuse(long workspaceId, ReviewAssignmentId assignment);
}
