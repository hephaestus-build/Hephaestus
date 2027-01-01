package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.CreateConnectionRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.NonNull;

@Schema(
        description = "Connect a Slack workspace. The answer is an address where a Slack admin approves the app.",
        example = ConnectSlackRequestDTO.EXAMPLE)
public record ConnectSlackRequestDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = ConnectSlackRequestDTO.KIND)
        @NonNull
        @NotNull
        String kind)
        implements CreateConnectionRequest {
    public static final String KIND = "SLACK";
    public static final String EXAMPLE = "{\"kind\":\"" + KIND + "\"}";

    @Override
    public IntegrationKind integration() {
        return IntegrationKind.SLACK;
    }
}
