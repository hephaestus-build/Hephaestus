package de.tum.cit.aet.hephaestus.workspaces.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.NonNull;

public record UpdateWorkspaceNameRequestDTO(
        @NonNull @NotBlank @Size(max = 120) String displayName) {}
