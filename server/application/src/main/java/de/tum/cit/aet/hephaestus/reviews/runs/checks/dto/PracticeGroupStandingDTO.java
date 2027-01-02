package de.tum.cit.aet.hephaestus.reviews.runs.checks.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.FeedbackSourceCountDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.PracticeStandingCheckDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.PracticeStanding;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.StandingBasis;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.TrendDirection;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.GuidanceSource;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record PracticeGroupStandingDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String groupSlug,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String groupName,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String groupDescription,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String groupIcon,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String groupColor,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) PracticeStanding standing,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String guidance,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        GuidanceSource guidanceSource,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        TrendDirection direction,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        TrendSupportDTO trendSupport,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Integer feedbackSpanDays,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Instant feedbackSince,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PracticeStandingCheckDTO> checks,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<FeedbackSourceCountDTO> sources,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The weakest basis among the practice verdicts the group standing averages. Absent"
                        + " without a verdict")
        @Nullable
        StandingBasis basis) {
    public PracticeGroupStandingDTO {
        checks = List.copyOf(checks);
        sources = List.copyOf(sources);
    }
}
