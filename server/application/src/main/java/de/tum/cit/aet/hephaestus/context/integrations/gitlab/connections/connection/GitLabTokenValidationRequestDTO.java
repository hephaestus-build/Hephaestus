package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import de.tum.cit.aet.hephaestus.organizations.workspaces.validation.ScmServerUrl;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import org.jspecify.annotations.Nullable;

/**
 * Request DTO for GitLab pre-creation checks (token validation and group listing).
 *
 * <p>The PAT is sent in the request body (not a header) because this is a POST
 * endpoint and the body is encrypted in transit via TLS.
 */
@Schema(description = "Request to validate a GitLab access token or list accessible groups before workspace creation")
public record GitLabTokenValidationRequestDTO(
        @NotBlank(message = "Access token is required")
        @Schema(description = "GitLab access token to validate", example = "your-gitlab-token")
        String accessToken,

        @Schema(
                description =
                        "The default GitLab instance this server reads from, which is also used when omitted; any other instance is refused.",
                example = "https://gitlab.example.com")
        @ScmServerUrl
        @Nullable
        String serverUrl,

        @Schema(
                description = "Full path of the group whose projects to list; no other request reads it",
                example = "my-org/my-team")
        @Nullable
        String groupFullPath) {
    @Override
    public String toString() {
        return "GitLabTokenValidationRequestDTO[accessToken=***, serverUrl=" + serverUrl + ", groupFullPath="
                + groupFullPath + "]";
    }
}
