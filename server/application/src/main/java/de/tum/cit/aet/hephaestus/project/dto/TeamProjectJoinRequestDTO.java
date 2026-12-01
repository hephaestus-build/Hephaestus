package de.tum.cit.aet.hephaestus.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.jspecify.annotations.NonNull;

@Schema(description = "The token of a team project's join link")
public record TeamProjectJoinRequestDTO(
        @Schema(description = "The secret part of the join link")
        @NonNull
        @NotNull
        @Pattern(regexp = "[A-Za-z0-9_-]{43}")
        String token) {}
