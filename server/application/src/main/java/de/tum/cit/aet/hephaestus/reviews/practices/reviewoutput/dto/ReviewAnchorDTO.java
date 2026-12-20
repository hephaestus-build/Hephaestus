package de.tum.cit.aet.hephaestus.reviews.practices.reviewoutput.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * An element of the submitted version that an observation cites. It stays in the list after the element is gone, so
 * the reader sees that a cited place is no longer available.
 *
 * @param snapshotId the element's snapshot, or null once the snapshot is gone: an end deletes the version's snapshots
 * @param label the element's stored label, or null whenever the element is not available: never a former label
 * @param versionNumber the version's number in its item, also after the version ended
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewAnchorDTO(
        @NonNull UUID versionId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        UUID snapshotId,

        @NonNull String elementId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String label,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int versionNumber) {}
