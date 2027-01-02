package de.tum.cit.aet.hephaestus.plans.programs;

import de.tum.cit.aet.hephaestus.plans.programs.ProgramDTO.ProgramPersonDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

record ProgramVersionDTO(
        @Schema(requiredMode = RequiredMode.REQUIRED) int number,

        @NonNull @Schema(description = "When this version was published for the first time")
        Instant publishedAt,

        @Schema(description = "The admin who wrote this version. Absent after that person is erased") @Nullable
        ProgramPersonDTO author,

        @NonNull ProgramDocument program) {}
