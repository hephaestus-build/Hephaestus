package de.tum.cit.aet.hephaestus.reviews.practices.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeLevel;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/** One practice of a review in its coverage by file. Its counts equal the review's coverage for this practice. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewCoveragePracticeDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String practiceSlug,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String practiceName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) PracticeLevel level,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewItemCountsDTO counts,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The single pair of an ITEM-level practice, shown as one row and never as a file. Null"
                        + " for a MEMBER-level practice, whose pairs are in files.")
        @Nullable
        ReviewPairDTO item) {}
