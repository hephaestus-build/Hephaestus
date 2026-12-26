package de.tum.cit.aet.hephaestus.practices.practice.dto;

import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.jspecify.annotations.Nullable;

/** The state to move a draft practice to. Only {@code ACTIVE} is a change a draft can make. */
public record ChangePracticeStateRequestDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotNull
        PracticeState state,

        @Nullable @Pattern(regexp = "[1-9][0-9]*") String expectedVersionId) {}
