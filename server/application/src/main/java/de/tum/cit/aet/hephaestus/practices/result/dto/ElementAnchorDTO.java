package de.tum.cit.aet.hephaestus.practices.result.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import org.jspecify.annotations.NonNull;

/** The element that the citation names in the reviewed version. */
public record ElementAnchorDTO(
        @NonNull String versionId,
        @NonNull String snapshotKey,
        @NonNull String elementId,
        @NonNull String kind,
        // A stored citation names the label as its anchor recorded it, so every read of stored JSON maps it here.
        @JsonAlias("labelAtCapture") @NonNull String label) {}
