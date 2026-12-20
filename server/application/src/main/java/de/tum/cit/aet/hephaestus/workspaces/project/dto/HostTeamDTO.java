package de.tum.cit.aet.hephaestus.workspaces.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

@Schema(description = "A team project that an editor host's session may act for, with the workspace that owns it")
public record HostTeamDTO(
        @NonNull UUID teamId,
        @NonNull String teamName,
        @NonNull String workspaceSlug,
        @NonNull String workspaceName) {}
