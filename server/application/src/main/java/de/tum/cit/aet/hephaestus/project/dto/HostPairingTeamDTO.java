package de.tum.cit.aet.hephaestus.project.dto;

import java.util.UUID;
import org.jspecify.annotations.NonNull;

public record HostPairingTeamDTO(
        @NonNull String workspaceSlug,
        @NonNull String workspaceName,
        @NonNull UUID teamId,
        @NonNull String teamName) {}
