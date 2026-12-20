package de.tum.cit.aet.hephaestus.reviews.practices.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Which files a review covered, practice by practice. Only {@code SHOWN} carries rows: {@code UNAVAILABLE} carries empty
 * lists and no counts. Current team members can read coverage for their team's reviews. Files and excluded files
 * each list at most 10,000 entries in path order.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewFileCoverageDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID reviewId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewStatus status,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "Coverage is SHOWN or UNAVAILABLE. Team review coverage requires current team membership.")
        ReviewContentState contentState,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ReviewCoveragePracticeDTO> practices,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The files with pairs, sorted by path")
        List<ReviewCoverageFileDTO> files,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "How many files have pairs, before the cap. Null unless the content is SHOWN.")
        @Nullable
        Integer fileCount,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Whether files stops at the cap")
        boolean truncated,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The files that the inventory left out before planning, sorted by path. Null when the"
                        + " review has no inventory, and once the scan's raw proof expired: then it is not known which"
                        + " files were left out.")
        @Nullable
        List<ReviewExcludedFileDTO> excluded,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "How many files the inventory left out, before the cap. Null unless the content is"
                        + " SHOWN and the exclusions are known.")
        @Nullable
        Integer excludedCount,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Whether excluded stops at the cap. Null when the exclusions are not known.")
        @Nullable
        Boolean excludedTruncated) {}
