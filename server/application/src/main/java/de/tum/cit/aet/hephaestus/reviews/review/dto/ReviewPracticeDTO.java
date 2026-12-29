package de.tum.cit.aet.hephaestus.reviews.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewPracticeDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String practiceSlug,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String practiceName,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, type = "string", pattern = "^[1-9][0-9]*$") @Nullable
        String practiceVersionId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Integer number,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewPracticeStage status,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String reason,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The practice's items by what became of them. While its result is pending, only listed is"
                        + " set")
        ReviewItemCountsDTO itemCounts,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The practice's outcome counts; null for a personal review, whose observations are"
                        + " private")
        @Nullable
        ReviewResultCountsDTO results,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) PracticeLevel level,

        @Schema(
                requiredMode = Schema.RequiredMode.NOT_REQUIRED,
                description = "On the review detail, up to 20 failed steps that the reader can see, newest first")
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Nullable
        ReviewFailuresDTO failures) {}
