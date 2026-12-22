package de.tum.cit.aet.hephaestus.connections.provider.github.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.CreateConnectionRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.NonNull;

@Schema(
        description = "Connect GitHub. The answer is an address where a GitHub owner installs the GitHub App.",
        example = ConnectGitHubRequestDTO.EXAMPLE)
public record ConnectGitHubRequestDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = ConnectGitHubRequestDTO.KIND)
        @NonNull
        @NotNull
        String kind)
        implements CreateConnectionRequest {
    public static final String KIND = "GITHUB";
    public static final String EXAMPLE = "{\"kind\":\"" + KIND + "\"}";

    @Override
    public IntegrationKind integration() {
        return IntegrationKind.GITHUB;
    }
}
