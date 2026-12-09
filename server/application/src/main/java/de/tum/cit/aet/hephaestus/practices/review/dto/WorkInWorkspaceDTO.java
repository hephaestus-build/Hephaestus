package de.tum.cit.aet.hephaestus.practices.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.practices.trace.dto.OwnItemTraceDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "A workspace of the caller that knows a piece of work")
@JsonInclude(JsonInclude.Include.ALWAYS)
public record WorkInWorkspaceDTO(
        @NonNull WorkspaceRefDTO workspace,
        @NonNull ReviewContextDTO context,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "The trace of the caller's latest own review of the work; null when there is none, and"
                        + " when it could not be read")
        @Nullable
        OwnItemTraceDTO trace,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The trace could not be read, so a null trace does not say that there is no review")
        boolean traceUnavailable) {

    @Schema(description = "A workspace of the caller")
    public record WorkspaceRefDTO(
            @NonNull String slug, @NonNull String displayName) {}
}
