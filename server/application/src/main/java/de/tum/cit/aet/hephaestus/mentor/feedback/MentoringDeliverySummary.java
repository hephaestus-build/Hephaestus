package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReasonCountDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;

record MentoringDeliverySummary(
        @Schema(requiredMode = RequiredMode.REQUIRED) MentoringFeedbackPeriod current,
        @Schema(requiredMode = RequiredMode.REQUIRED) MentoringFeedbackPeriod previous,
        @Schema(requiredMode = RequiredMode.REQUIRED) List<ReasonCountDTO> openFailures) {}
