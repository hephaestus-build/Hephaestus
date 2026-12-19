package de.tum.cit.aet.hephaestus.workspaces.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;

@Schema(description = "The workspace of the team project that a join link leads to")
public record TeamProjectJoinWorkspaceDTO(
        @Schema(description = "The workspace's slug, for its links") @NonNull
        String slug,

        @Schema(description = "The workspace's name, as its members see it") @NonNull
        String name) {}
