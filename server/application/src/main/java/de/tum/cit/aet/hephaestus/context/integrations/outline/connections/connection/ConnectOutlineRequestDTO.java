package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.CreateConnectionRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.NonNull;

@Schema(description = "Connect or reconnect an Outline workspace", example = ConnectOutlineRequestDTO.EXAMPLE)
public record ConnectOutlineRequestDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = ConnectOutlineRequestDTO.KIND)
        @NonNull
        @NotNull
        String kind,

        @Schema(
                description = "The address of Outline. The instance operator approves each address.",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NonNull
        @NotBlank(message = "Enter the address of your Outline.")
        @Size(min = 1, max = 512, message = "An address has 1 to 512 characters.")
        String serverUrl,

        @Schema(description = "Outline API key", requiredMode = Schema.RequiredMode.REQUIRED)
        @NonNull
        @NotBlank(message = "Enter an Outline API key.")
        @Size(min = 1, max = 512, message = "An API key has 1 to 512 characters.")
        String apiKey)
        implements CreateConnectionRequest {
    public static final String KIND = "OUTLINE";
    public static final String EXAMPLE =
            "{\"kind\":\"" + KIND + "\",\"serverUrl\":\"https://wiki.example.com\",\"apiKey\":\"example-token\"}";

    @Override
    public String token() {
        return apiKey;
    }

    @Override
    public IntegrationKind integration() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public String toString() {
        return "ConnectOutlineRequestDTO[serverUrl=" + serverUrl + ", token=***]";
    }
}
