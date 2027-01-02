package de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.NonNull;

public record GitHubInstallationClaimRequestDTO(
        @Schema(description = "The code that GitHub returned to the setup page; it is used once and never stored")
        @NotBlank
        @Size(max = 255)
        @NonNull
        String code,

        @Schema(description = "The workspace that the GitHub account owner administers and wants to connect")
        @Size(max = 64)
        @NotBlank
        @NonNull
        String workspaceSlug) {
    @Override
    public String toString() {
        return "GitHubInstallationClaimRequestDTO[code=***, workspaceSlug=" + workspaceSlug + "]";
    }
}
