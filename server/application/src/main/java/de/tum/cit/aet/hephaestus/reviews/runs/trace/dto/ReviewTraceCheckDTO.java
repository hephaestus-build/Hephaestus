package de.tum.cit.aet.hephaestus.reviews.runs.trace.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.findings.dto.ProblemSummaryDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewTraceCheckDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String practiceSlug,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "What the check is about: the reviewed work, or one file of a reviewed repository")
        ItemRefDTO item,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) CheckOutcome outcome,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Severity severity,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String summary,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Whether the evidence may not be read any more. Then the check has no summary, no"
                        + " problems and no places.")
        boolean evidenceHidden,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant recordedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ProblemSummaryDTO> problems,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Where the evidence is. getReviewCheck has the quotes. Empty as well for a check of the"
                        + " earlier check model with a citation that names no source.")
        List<EvidencePlaceDTO> places) {
    public ReviewTraceCheckDTO {
        problems = List.copyOf(problems);
        places = List.copyOf(places);
    }
}
