package de.tum.cit.aet.hephaestus.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "The latest review that the session's account may read of work that held one editor node")
public record HostNodeFeedbackDTO(
        @Schema(
                description = "Absent where no such review exists and where the account may read none: the two"
                        + " answers are the same.")
        @Nullable
        HostNodeReviewDTO latest) {

    /** The review, with the team and the item that a host opens it under. */
    public record HostNodeReviewDTO(
            @NonNull String workspaceSlug,
            @NonNull UUID teamId,
            @Schema(requiredMode = RequiredMode.REQUIRED) long itemId,
            @NonNull UUID reviewId,
            @NonNull Instant requestedAt) {}
}
