package de.tum.cit.aet.hephaestus.reviews.runs.checks.history.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.OutcomeVectorDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.OwnFeedbackRefDTO;
import de.tum.cit.aet.hephaestus.reviews.findings.dto.CheckListDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.OwnItemReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ProfileReviewDetailDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewRefDTO review,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<CheckListDTO> checks,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<OwnFeedbackRefDTO> feedback,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OwnItemReviewDTO trace,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OutcomeVectorDTO practiceOutcomes) {
    public ProfileReviewDetailDTO {
        checks = List.copyOf(checks);
        feedback = List.copyOf(feedback);
    }
}
