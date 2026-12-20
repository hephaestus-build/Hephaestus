package de.tum.cit.aet.hephaestus.reviews.practices.review.dto;

import de.tum.cit.aet.hephaestus.reviews.practices.trace.dto.OwnItemTraceDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "A workspace of the caller that knows a piece of work")
public record WorkInWorkspaceDTO(
        @NonNull WorkspaceRefDTO workspace,
        @NonNull ReviewContextDTO context,

        @Schema(description = "The trace of the caller's latest own review, if one exists and could be read") @Nullable
        OwnItemTraceDTO trace,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The trace could not be read, so its absence does not mean there is no review")
        boolean traceUnavailable) {

    @Schema(description = "A workspace of the caller")
    public record WorkspaceRefDTO(
            @NonNull String slug, @NonNull String displayName) {}
}
