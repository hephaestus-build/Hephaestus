package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(description = "The code hosts that a workspace of this instance can connect, and who may create a workspace")
public record InstanceToolsDTO(
        @NonNull @Schema(description = "The code hosts that can be connected now, one entry for each server")
        List<InstanceToolDTO> available,

        @Schema(description = "Who may create workspaces: under ADMIN_ONLY, only the admins of the organization")
        WorkspaceProperties.CreationPolicy creationPolicy) {
    @Schema(description = "A code host that a workspace can connect")
    public record InstanceToolDTO(
            @NonNull IntegrationKind kind,

            @NonNull
            @Schema(
                    description = "Where the setup goes: the installation page of the instance's app, or the origin of"
                            + " the server that the access token is for",
                    example = "https://git.example.com")
            String setupUrl) {}
}
