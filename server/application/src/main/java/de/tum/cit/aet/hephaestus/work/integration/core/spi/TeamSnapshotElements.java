package de.tum.cit.aet.hephaestus.work.integration.core.spi;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Where a cited element sits in submitted work, for a module that does not store it (ADR 0165). The module that stores
 * submitted work implements it. The label is team content: this port checks no membership and reads no version state,
 * so the caller applies the audience rule of the review first and asks {@link SubmittedVersions} whether the version is
 * still available.
 */
public interface TeamSnapshotElements {
    /**
     * The version and the label of each requested element of this team and workspace. An element that the
     * team does not hold is absent.
     */
    Map<ElementRef, Located> locate(long workspaceId, UUID teamId, Collection<ElementRef> elements);

    /** One element of one snapshot; its id means nothing in another snapshot. */
    record ElementRef(UUID snapshotId, String elementId) {}

    /** The version whose snapshot holds the element, and what a person calls the element. */
    record Located(UUID versionId, String label) {}
}
