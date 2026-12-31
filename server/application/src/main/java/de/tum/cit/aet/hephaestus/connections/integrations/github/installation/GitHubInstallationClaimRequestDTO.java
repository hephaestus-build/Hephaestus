package de.tum.cit.aet.hephaestus.connections.integrations.github.installation;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record GitHubInstallationClaimRequestDTO(
        @Schema(description = "The code that GitHub returned to the setup page; it is used once and never stored")
        @NotBlank
        @Size(max = 255)
        @NonNull
        String code,

        @Schema(
                description =
                        "The workspace that gets the connection. The caller must be an admin of it and an owner of the GitHub account. Absent to let the installation have its own workspace")
        @Size(max = 64)
        @Nullable
        String workspaceSlug) {
    @Override
    public String toString() {
        return "GitHubInstallationClaimRequestDTO[code=***, workspaceSlug=" + workspaceSlug + "]";
    }
}
