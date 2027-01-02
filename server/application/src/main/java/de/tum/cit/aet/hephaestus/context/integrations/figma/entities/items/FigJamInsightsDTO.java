package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.context.queries.WorkCountDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(
        name = "FigJamInsights",
        description =
                "Your own boards that match the filter. Each number of boards has the query that lists exactly those boards")
public record FigJamInsightsDTO(
        @NonNull WorkCountDTO boards,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Submissions of these boards that match the filter")
        int submissions,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Sticky notes in the newest submission of each of these boards")
        int stickies,

        @NonNull Instant asOf,

        @NonNull @Schema(description = "Days in UTC with a submission, oldest first")
        List<FigJamDayDTO> days) {

    @Schema(name = "FigJamDay")
    public record FigJamDayDTO(
            @NonNull LocalDate day,

            @NonNull @Schema(description = "Boards that you submitted on this day")
            WorkCountDTO boards,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int submissions) {}

    @Schema(name = "FigJamBoardRow")
    public record FigJamBoardRowDTO(
            @NonNull String id,
            @NonNull Visible reference,

            @NonNull @Schema(description = "Your newest submission")
            Instant submittedAt,

            @NonNull @Schema(description = "When Hephaestus deletes your newest submission")
            Instant expiresAt,

            @NonNull CapturedExtent extent,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Submissions that match the filter")
            int submissions,

            @Nullable @Schema(description = "Absent if the newest submission was deleted just now")
            Integer sections,

            @Nullable @Schema(description = "Absent as with sections")
            Integer stickies) {}
}
