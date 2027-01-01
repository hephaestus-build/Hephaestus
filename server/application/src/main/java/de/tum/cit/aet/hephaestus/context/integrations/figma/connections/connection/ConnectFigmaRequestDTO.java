package de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.CreateConnectionRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

@Schema(
        description = "Connect Figma. Open the returned address to approve the workspace app.",
        example = ConnectFigmaRequestDTO.EXAMPLE)
public record ConnectFigmaRequestDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = "FIGMA") @NotNull
        String kind) implements CreateConnectionRequest {
    public static final String EXAMPLE = "{\"kind\":\"FIGMA\"}";

    @Override
    public IntegrationKind integration() {
        return IntegrationKind.FIGMA;
    }
}
