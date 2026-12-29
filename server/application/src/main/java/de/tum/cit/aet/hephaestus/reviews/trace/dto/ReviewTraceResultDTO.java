package de.tum.cit.aet.hephaestus.reviews.trace.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ProblemSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPersonDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewTraceResultDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String practiceSlug,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "What the result is about: the reviewed work, or one file of a reviewed repository")
        ItemRefDTO item,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Who the result is about. Null when the source or the member is unavailable.")
        @Nullable
        ReviewTraceSubjectDTO subject,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ResultOutcome outcome,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Severity severity,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String summary,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Whether the evidence may not be read any more. Then the result has no summary, no"
                        + " problems and no places.")
        boolean evidenceHidden,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant recordedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ProblemSummaryDTO> problems,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Where the evidence is. getReviewResult has the quotes. Empty as well for a result of the"
                        + " earlier result model with a citation that names no source.")
        List<EvidencePlaceDTO> places) {
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record ReviewTraceSubjectDTO(
            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Null for a result about the work as a whole.")
            @Nullable
            ReviewPersonDTO person) {}

    public ReviewTraceResultDTO {
        problems = List.copyOf(problems);
        places = List.copyOf(places);
    }
}
