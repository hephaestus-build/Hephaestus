package de.tum.cit.aet.hephaestus.workspaces.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;

@Schema(description = "The token of a team project's join link")
public record TeamProjectJoinRequestDTO(
        @Schema(
                description = "The secret part of the join link",
                requiredMode = Schema.RequiredMode.REQUIRED,
                pattern = "[A-Za-z0-9_-]{43}")
        @NonNull
        String token) {
    @Override
    public String toString() {
        return "TeamProjectJoinRequestDTO[token=***]";
    }
}
