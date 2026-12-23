package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.CreateConnectionRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.NonNull;

@Schema(
        description = "Reconnect the GitLab group that this workspace was created with. "
                + "Create a workspace to connect another group.",
        example = ReconnectGitLabRequestDTO.EXAMPLE)
public record ReconnectGitLabRequestDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = ReconnectGitLabRequestDTO.KIND)
        @NonNull
        @NotNull
        String kind,

        @Schema(
                description = "A GitLab access token that can read the group",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NonNull
        @NotBlank(message = "Enter an access token to reconnect GitLab.")
        @Size(min = 1, max = 512, message = "An access token has 1 to 512 characters.")
        String accessToken)
        implements CreateConnectionRequest {
    public static final String KIND = "GITLAB";
    public static final String EXAMPLE = "{\"kind\":\"" + KIND + "\",\"accessToken\":\"example-token\"}";

    @Override
    public String token() {
        return accessToken;
    }

    @Override
    public IntegrationKind integration() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public String toString() {
        return "ReconnectGitLabRequestDTO[accessToken=***]";
    }
}
