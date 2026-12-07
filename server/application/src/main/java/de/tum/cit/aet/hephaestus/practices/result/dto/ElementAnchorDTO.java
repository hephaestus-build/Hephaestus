package de.tum.cit.aet.hephaestus.practices.result.dto;

import org.jspecify.annotations.NonNull;

/** The element that the citation names in the reviewed version. */
public record ElementAnchorDTO(
        @NonNull String versionId,
        @NonNull String snapshotKey,
        @NonNull String elementId,
        @NonNull String kind,
        @NonNull String label) {

    /** Whether every field was stored: an anchor from a prerelease can lack one. */
    boolean complete() {
        return versionId != null && snapshotKey != null && elementId != null && kind != null && label != null;
    }
}
