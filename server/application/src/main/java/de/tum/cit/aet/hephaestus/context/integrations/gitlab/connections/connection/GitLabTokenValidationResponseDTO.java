package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;

/** The user of a GitLab token that GitLab accepts. A group access token has a bot user of its own. */
@Schema(description = "The GitLab user of an accepted token")
public record GitLabTokenValidationResponseDTO(
        @NonNull @Schema(description = "GitLab username of the token's user")
        String username,

        @NonNull @Schema(description = "GitLab numeric ID of the token's user")
        Long userId) {}
