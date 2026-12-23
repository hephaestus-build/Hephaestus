package de.tum.cit.aet.hephaestus.workspaces.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import org.jspecify.annotations.Nullable;

/**
 * Response DTO for GitLab PAT pre-creation validation.
 */
@Schema(description = "Result of GitLab access token validation")
public record GitLabTokenValidationResponseDTO(
        @Schema(description = "Whether the token is valid", requiredMode = RequiredMode.REQUIRED)
        boolean valid,

        @Nullable @Schema(description = "Username of the token owner (personal tokens) or group name (group tokens)")
        String username,

        @Nullable @Schema(description = "GitLab user ID or group ID")
        Long userId,

        @Nullable @Schema(description = "Error message if validation failed")
        String error) {
    public static GitLabTokenValidationResponseDTO success(String username, Long userId) {
        return new GitLabTokenValidationResponseDTO(true, username, userId, null);
    }

    public static GitLabTokenValidationResponseDTO failure(String error) {
        return new GitLabTokenValidationResponseDTO(false, null, null, error);
    }
}
