package de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.CreateConnectionRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(
        description =
                "Connect GitHub. Without a token, the answer is an address where a GitHub owner installs the GitHub "
                        + "App. With a token, the workspace reads the same GitHub account again as before the disconnect.",
        example = ConnectGitHubRequestDTO.EXAMPLE)
public record ConnectGitHubRequestDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = ConnectGitHubRequestDTO.KIND)
        @NonNull
        @NotNull
        String kind,

        @Schema(description = "A GitHub personal access token, for a workspace that was connected with one before")
        @Nullable
        @Pattern(regexp = "[\\s\\S]*\\S[\\s\\S]*", message = "Enter an access token to reconnect GitHub.")
        @Size(max = 512, message = "An access token has at most 512 characters.")
        String accessToken,

        @Nullable @Positive Long connectionId)
        implements CreateConnectionRequest {
    public static final String KIND = "GITHUB";
    public static final String EXAMPLE = "{\"kind\":\"" + KIND + "\"}";

    @AssertTrue(message = "To reconnect with a token, give the connection ID and the token together.")
    @Schema(hidden = true)
    private boolean isTargetConsistent() {
        return (connectionId == null) == (accessToken == null);
    }

    @Override
    public @Nullable String token() {
        return accessToken;
    }

    @Override
    public IntegrationKind integration() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public String toString() {
        return "ConnectGitHubRequestDTO[accessToken=" + (accessToken == null ? "none" : "***") + "]";
    }
}
