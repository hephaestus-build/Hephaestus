package de.tum.cit.aet.hephaestus.work.submission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import org.jspecify.annotations.NonNull;

/** The submitted work that a team work end ends earlier than planned: what a request answers, and what confirms it. */
@Schema(
        description = "The submitted work that the change ends earlier than planned, with the values from the"
                + " retention-shortens answer.")
public record TeamWorkShorteningDTO(
        @Schema(description = "How many submitted versions end earlier than planned.") @NonNull @NotNull
        Long versionsShortened,

        @Schema(description = "How many of them end at once.") @NonNull @NotNull
        Long versionsEndedNow,

        @Schema(description = "The new end of these versions.") @NonNull @NotNull
        Instant keepUntil) {}
