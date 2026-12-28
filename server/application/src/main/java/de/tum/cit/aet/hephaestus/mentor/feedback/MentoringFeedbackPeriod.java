package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReasonCountDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

record MentoringFeedbackPeriod(
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant from,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant to,
        @Schema(requiredMode = RequiredMode.REQUIRED) List<StageCount> stages,
        @Schema(requiredMode = RequiredMode.REQUIRED) List<ReasonCountDTO> withholdingReasons) {

    @Schema(name = "MentoringFeedbackStage")
    enum Stage {
        PREPARED,
        SENT,
        WITHHELD,
        SEEN,
        ANSWERED,
        ADDRESSED
    }

    @Schema(name = "MentoringFeedbackStageCount")
    record StageCount(
            @Schema(requiredMode = RequiredMode.REQUIRED) Stage stage,

            @Schema(description = "Null if the event or the remainder could identify a small group of developers.")
            @Nullable
            Long pieces) {}
}
