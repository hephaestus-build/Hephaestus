package de.tum.cit.aet.hephaestus.practices.review.dto;

import de.tum.cit.aet.hephaestus.core.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.practices.result.dto.ResultListDTO;
import de.tum.cit.aet.hephaestus.practices.trace.dto.OwnItemTraceDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(
        description = "What one workspace of the caller knows about a piece of work, as the caller's own reads of"
                + " that workspace return it: the review context, the latest own review's trace, the recorded"
                + " feedback comments and the first page of the own results")
public record WorkInWorkspaceDTO(
        @NonNull WorkspaceRefDTO workspace,
        @NonNull ReviewContextDTO context,

        @Schema(description = "The trace of the caller's latest own review of the work; absent when there is none")
        @Nullable
        OwnItemTraceDTO trace,

        @NonNull DeliveredWorkFeedbackDTO feedback,

        @Schema(description = "The caller's own results on the work that a person can read, most actionable first")
        @NonNull
        OffsetPageDTO<ResultListDTO> results) {

    @Schema(description = "A workspace of the caller")
    public record WorkspaceRefDTO(
            @NonNull String slug, @NonNull String displayName) {}
}
