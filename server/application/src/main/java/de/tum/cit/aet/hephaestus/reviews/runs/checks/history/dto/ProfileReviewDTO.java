package de.tum.cit.aet.hephaestus.reviews.runs.checks.history.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.OwnFeedbackRefDTO;
import de.tum.cit.aet.hephaestus.reviews.findings.dto.CheckListDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ProfileReviewDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewRefDTO review,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<CheckListDTO> checks,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<OwnFeedbackRefDTO> feedback,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "This review's place among the reader's reviews of its work, oldest first,"
                        + " whatever the list's filters keep")
        int positionOnWork,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "How many reviews of its work recorded something about the reader")
        int totalOnWork) {
    public ProfileReviewDTO {
        checks = List.copyOf(checks);
        feedback = List.copyOf(feedback);
    }
}
