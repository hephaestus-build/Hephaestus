package de.tum.cit.aet.hephaestus.reviews.runs.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.learning.practice.dto.GroupRefDTO;
import de.tum.cit.aet.hephaestus.platform.privacy.counts.SmallCounts;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewOverviewCheckCountsDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(
        description = "One practice's counts, without personal reviews. A row read from 1 to "
                + (SmallCounts.MINIMUM - 1)
                + " reviews is withheld. A breakdown that could reveal a withheld bucket is also null."
                + " Rows with both breakdowns withheld come after the shown rows.")
public record ReviewPracticeCountsDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String practiceSlug,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String practiceName,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        GroupRefDTO group,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ReviewOverviewCheckCountsDTO checks,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Integer resultsMarkedIncorrect,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ReviewOverviewFeedbackCountsDTO feedback) {}
