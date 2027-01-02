package de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.reviewoutput.dto.ReviewBoundCheckDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.LineageKind;
import de.tum.cit.aet.hephaestus.reviews.findings.dto.ProblemSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewRefDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.feedback.dto.ReviewBoundFeedbackDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewLineageNodeDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LineageKind kind,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ItemRefDTO item,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ReviewRefDTO review,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ReviewBoundCheckDTO check,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ProblemSummaryDTO problem,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ReviewBoundFeedbackDTO feedback) {}
