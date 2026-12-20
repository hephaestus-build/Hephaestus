package de.tum.cit.aet.hephaestus.workspaces.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "The latest review that the session's account may read of the item that a source key went to")
public record HostSourceReviewDTO(
        @Schema(
                description = "Absent for an unknown key, a key of another team or workspace, and a review that"
                        + " the account may not read: the answers are the same.")
        @Nullable
        HostLatestReviewDTO latest) {

    /** The review, with the item of the team that a host opens it under. */
    public record HostLatestReviewDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) long itemId,
            @NonNull UUID reviewId,
            @NonNull Instant requestedAt) {}
}
