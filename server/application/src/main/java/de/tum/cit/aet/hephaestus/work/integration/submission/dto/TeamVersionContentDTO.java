package de.tum.cit.aet.hephaestus.work.integration.submission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** One submitted version as it was captured, for the team's members. A version that cannot be read has no snapshot. */
public record TeamVersionContentDTO(
        @NonNull TeamVersionDTO version,
        @NonNull List<TeamSnapshotDTO> snapshots) {

    public record TeamSnapshotDTO(
            @NonNull UUID snapshotId,

            @Schema(description = "The submitted document, exactly as it was captured") @NonNull
            String document,

            @Schema(description = "What a review can cite in the document, in the order in which a review reads it")
            @NonNull
            List<TeamElementDTO> elements,

            @Schema(description = "What the capture left out. Empty when the document holds the whole selection.")
            @NonNull
            List<TeamLeftOutDTO> leftOut) {}

    public record TeamElementDTO(
            @Schema(description = "Unique in its snapshot. It names nothing in another version.") @NonNull
            String elementId,

            @NonNull String kind,
            @NonNull String label,
            @Nullable String parentElementId,
            @NonNull String text) {}

    public record TeamLeftOutDTO(
            @Schema(description = "The kind of content, such as IMAGE or HIDDEN. Later versions can name more.")
            @NonNull
            String code,

            @Schema(requiredMode = RequiredMode.REQUIRED) int count) {}
}
