package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.dto.FigJamNodeDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(name = "FigJamBoard", description = "Your newest submission of one board")
public record FigJamBoardDTO(
        @NonNull Instant submittedAt,

        @NonNull @Schema(description = "When Hephaestus deletes this submission")
        Instant expiresAt,

        @NonNull CapturedExtent extent,

        @NonNull @Schema(description = "Your submissions of this board that are still stored, newest first")
        List<FigJamSubmissionDTO> submissions,

        @NonNull @Schema(description = "In the order of the board")
        List<FigJamNodeDTO> nodes,

        @NonNull @Schema(description = "What the plugin did not send, by reason")
        List<FigJamLeftOutDTO> leftOut) {

    @Schema(name = "FigJamSubmission")
    public record FigJamSubmissionDTO(
            @NonNull @Schema(description = "The revision that a review of this submission names")
            String revision,

            @NonNull Instant submittedAt) {}

    @Schema(name = "FigJamLeftOut")
    public record FigJamLeftOutDTO(
            @NonNull String reason,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int count) {}

    @Override
    public String toString() {
        return "FigJamBoardDTO[redacted]";
    }
}
