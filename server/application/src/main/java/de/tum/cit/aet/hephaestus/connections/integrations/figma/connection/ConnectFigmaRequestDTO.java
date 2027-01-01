package de.tum.cit.aet.hephaestus.connections.integrations.figma.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.CreateConnectionRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

@Schema(description = "Connect Figma. Open the returned address to approve the workspace app.", example = "{\"kind\":\"FIGMA\"}")
public record ConnectFigmaRequestDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = "FIGMA") @NotNull String kind)
        implements CreateConnectionRequest {
    @Override
    public IntegrationKind integration() {
        return IntegrationKind.FIGMA;
    }
}
