package de.tum.cit.aet.hephaestus.work.submission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record SetTeamProjectWorkEndRequestDTO(
        @Schema(description = "The day the team project's work ends.") @NonNull @NotNull
        LocalDate endsOn,

        @Schema(
                description =
                        "Confirms a change that ends the project's submitted work earlier than planned, which cannot be"
                                + " undone. Send the three values from the 409 retention-shortens answer. If they differ from"
                                + " the current values, the request answers 409 again with the current ones. Not needed when"
                                + " no work ends earlier.")
        @Nullable
        @Valid
        TeamWorkShorteningDTO confirm) {}
