package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.checks.reviewoutput.dto.ReviewBoundCheckDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record FeedbackBasisDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID checkId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        UUID problemId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int ordinal,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewBoundCheckDTO check) {}
