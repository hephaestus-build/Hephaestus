package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(description = "The providers that a new workspace can start with, and who may create one")
public record WorkspaceProvidersDTO(
        @NonNull @Schema(description = "The providers that are available now")
        List<AvailableWorkspaceProviderDTO> available,

        @Schema(description = "Who may create workspaces — ADMIN_ONLY restricts creation to instance admins")
        WorkspaceProperties.CreationPolicy creationPolicy) {
    @Schema(description = "A provider that a new workspace can start with")
    public record AvailableWorkspaceProviderDTO(
            @NonNull IntegrationKind kind,

            @NonNull
            @Schema(
                    description = "Where the setup goes: the installation page of the instance's app, or the origin of"
                            + " the server that the access token is for",
                    example = "https://git.example.com")
            String setupUrl) {}
}
