package de.tum.cit.aet.hephaestus.work.spi;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The elements of one pinned version of a team's or a member's submitted work, for the review that names the element a
 * citation cites (ADR 0165). The module that stores submitted work implements it. It keeps its rows and its staged
 * paths: a caller gets immutable spans and identifiers, never a stored row.
 */
public interface TeamVersionElements {
    /** The item kinds whose versions this reads. */
    Set<ItemKind> kinds();

    /** Whether this reads the versions of the item. */
    boolean supports(ItemRef item);

    /**
     * Every element of every snapshot of exactly this version of this item, of this kind and in this workspace, while
     * the version is available. It is empty when the version is not available or belongs to another item, kind or
     * workspace. Elements never change, so an element read here is the one that the review saw.
     */
    List<ElementSpan> elements(long workspaceId, long itemId, ItemKind kind, UUID versionId);

    /** The snapshot that a cited source and path name, as the capture staged it. It only parses and reads nothing. */
    Optional<SnapshotRef> snapshot(String source, String path);

    /** One snapshot of a version: whether it is the work itself or material about it, and its key. */
    record SnapshotRef(String role, String key) {}

    /** One element of a snapshot, with the lines of the snapshot's text that hold it. */
    record ElementSpan(
            SnapshotRef snapshot, String elementId, String kind, String label, int firstLine, int lastLine) {}
}
