package de.tum.cit.aet.hephaestus.reviews.runs.trace.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.version.ReviewOn;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewCheckCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.reviewoutput.dto.ReasonCountDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record PracticeTraceEntryDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String practiceSlug,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) FeedbackMode feedbackMode,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewOn reviewOn,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        AboutRole about,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ReviewRefDTO review,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The outcome counts of the review; null without a review, and for a personal review,"
                        + " whose checks are private")
        @Nullable
        ReviewCheckCountsDTO checks,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ReasonCountDTO> withheldReasons) {
    public PracticeTraceEntryDTO {
        withheldReasons = List.copyOf(withheldReasons);
    }
}
