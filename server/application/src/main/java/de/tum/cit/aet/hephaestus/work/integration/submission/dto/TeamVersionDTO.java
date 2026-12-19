package de.tum.cit.aet.hephaestus.work.integration.submission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** One submitted version of a team's work, as the team's members list it. It names no submitter. */
public record TeamVersionDTO(
        @NonNull UUID versionId,

        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The item that this is a version of")
        long itemId,

        @Schema(
                requiredMode = RequiredMode.REQUIRED,
                description = "The version's number in its item. A number is never used again.")
        int number,

        @Schema(description = "What the team called the work. Absent when it has no title or is no longer available.")
        @Nullable
        String title,

        @NonNull Instant submittedAt,

        @Schema(
                requiredMode = RequiredMode.REQUIRED,
                description = "Whether the content can still be read. A version that has ended never becomes available"
                        + " again.")
        boolean available) {}
