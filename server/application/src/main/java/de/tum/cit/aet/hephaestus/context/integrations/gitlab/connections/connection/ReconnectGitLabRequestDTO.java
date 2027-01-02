package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.CreateConnectionRequest;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.organizations.workspaces.validation.ScmServerUrl;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.LinkedHashSet;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(
        description = "Give the group path to connect a group or the connection ID to reconnect it.",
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
        @NotBlank(message = "Enter a GitLab access token.")
        @Size(min = 1, max = 512, message = "An access token has 1 to 512 characters.")
        String accessToken,

        @Nullable @Positive Long connectionId,
        @Nullable @Size(min = 1, max = 255) String groupPath,
        @Nullable @Positive Long accountId,
        @Nullable @ScmServerUrl String serverUrl,
        @Nullable RepositorySelection repositorySelection,
        @Nullable List<@NotNull @Positive Long> selectedProjectIds)
        implements CreateConnectionRequest {
    public static final String KIND = "GITLAB";
    public static final String EXAMPLE =
            "{\"kind\":\"" + KIND + "\",\"accessToken\":\"example-token\",\"connectionId\":99}";

    public static ReconnectGitLabRequestDTO reconnect(String token, long id) {
        return new ReconnectGitLabRequestDTO(KIND, token, id, null, null, null, null, null);
    }

    @AssertTrue(message = "Give a group path and its project selection or the ID of a disconnected group.")
    @Schema(hidden = true)
    private boolean isTargetConsistent() {
        if (connectionId != null) {
            return groupPath == null
                    && accountId == null
                    && serverUrl == null
                    && repositorySelection == null
                    && selectedProjectIds == null;
        }
        if (groupPath == null || groupPath.isBlank()) return false;
        return repositorySelection == RepositorySelection.SELECTED
                ? selectedProjectIds != null && !selectedProjectIds.isEmpty()
                : selectedProjectIds == null;
    }

    @Override
    public @Nullable Source source() {
        return groupPath == null
                ? null
                : new Source(
                        groupPath,
                        accountId,
                        selectedProjectIds == null ? null : new LinkedHashSet<>(selectedProjectIds));
    }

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
