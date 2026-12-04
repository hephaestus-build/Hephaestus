package de.tum.cit.aet.hephaestus.integration.core.spi;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * The stored snapshots of submitted team versions (ADR 0165), by the key that a sealed citation's anchor names. The
 * module that stores submitted work implements it.
 */
public interface SubmittedSnapshots {

    /**
     * The id of each of {@code refs} that the workspace stores, in any version state: the caller applies the review's
     * own visibility first. An unknown snapshot is absent.
     */
    Map<SnapshotRef, UUID> ids(long workspaceId, Collection<SnapshotRef> refs);

    /** A snapshot, named by its key within its submitted version. */
    record SnapshotRef(UUID versionId, String snapshotKey) {}
}
