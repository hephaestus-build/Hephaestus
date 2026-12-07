package de.tum.cit.aet.hephaestus.practices.reviewoutput.dto;

import java.util.UUID;
import org.jspecify.annotations.NonNull;

/** An element of the submitted version that an observation cites. */
public record ReviewAnchorDTO(
        @NonNull UUID versionId,
        @NonNull UUID snapshotId,
        @NonNull String elementId) {}
