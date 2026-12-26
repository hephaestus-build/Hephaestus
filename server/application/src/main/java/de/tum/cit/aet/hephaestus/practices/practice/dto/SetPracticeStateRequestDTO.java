package de.tum.cit.aet.hephaestus.practices.practice.dto;

import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** Stops a practice in use ({@code STOPPED}) or resumes it ({@code ACTIVE}). */
public record SetPracticeStateRequestDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotNull
        PracticeState state) {}
