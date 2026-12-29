package de.tum.cit.aet.hephaestus.mentor.feedback.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewBoundResultDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record FeedbackBasisDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID resultId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        UUID problemId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int ordinal,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewBoundResultDTO result,

        @Schema(description = "The next assessment of this practice for the same person after delivery") @Nullable
        ReviewBoundResultDTO later) {}
