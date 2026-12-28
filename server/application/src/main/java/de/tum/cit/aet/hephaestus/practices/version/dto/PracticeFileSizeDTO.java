package de.tum.cit.aet.hephaestus.practices.version.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;

@Schema(description = "One file of a practice folder with its size")
public record PracticeFileSizeDTO(
        @NonNull String path,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long sizeBytes) {}
