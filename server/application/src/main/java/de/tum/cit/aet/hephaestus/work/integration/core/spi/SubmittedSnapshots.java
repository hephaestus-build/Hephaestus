package de.tum.cit.aet.hephaestus.work.integration.core.spi;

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

    /**
     * The stored label of each of {@code elements} whose version is {@link SubmittedVersions.State#AVAILABLE} at this
     * read, by the same rule as {@link SubmittedVersions#states}. Any other element is absent, also one whose row is
     * still stored after its version's expiry date passed. The label is team content: this port checks no membership,
     * so the caller applies the audience rule of the review that cites the element first (ADR 0167 decision 3).
     */
    Map<ElementRef, String> labels(long workspaceId, Collection<ElementRef> elements);

    /** A snapshot, named by its key within its submitted version. */
    record SnapshotRef(UUID versionId, String snapshotKey) {}

    /** An element, named by its id within its snapshot. */
    record ElementRef(UUID snapshotId, String elementId) {}
}
