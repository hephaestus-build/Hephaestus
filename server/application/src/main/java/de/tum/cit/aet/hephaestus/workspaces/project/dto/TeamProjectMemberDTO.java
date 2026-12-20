package de.tum.cit.aet.hephaestus.workspaces.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "A current member of a team project")
public record TeamProjectMemberDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long accountId,
        @NonNull String displayName,

        @Schema(description = "A login at one of the workspace's providers") @Nullable
        String login,

        @Nullable String avatarUrl) {}
