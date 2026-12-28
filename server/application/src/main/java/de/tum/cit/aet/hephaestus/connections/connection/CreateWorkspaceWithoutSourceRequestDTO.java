package de.tum.cit.aet.hephaestus.connections.connection;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import de.tum.cit.aet.hephaestus.platform.web.ReadableName;
import de.tum.cit.aet.hephaestus.workspaces.validation.WorkspaceSlug;
import de.tum.cit.aet.hephaestus.workspaces.validation.WorkspaceSlugValidator;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

public record CreateWorkspaceWithoutSourceRequestDTO(
        @NotBlank(message = "Workspace slug is required")
        @WorkspaceSlug
        @Schema(
                description = "Non-reserved lowercase ASCII DNS label. Consecutive hyphens are prohibited.",
                pattern = WorkspaceSlugValidator.LABEL_PATTERN,
                minLength = WorkspaceSlugValidator.MIN_LENGTH,
                maxLength = WorkspaceSlugValidator.MAX_LENGTH,
                example = "my-workspace")
        @Nullable
        String workspaceSlug,

        @NotBlank(message = "Display name is required")
        @Size(max = 120, message = "Display name must not exceed 120 characters")
        @ReadableName
        @Schema(description = "Human-readable name of the workspace", example = "My Workspace")
        @Nullable
        String displayName) {
    @JsonAnySetter
    private void rejectUnknownField(String field, @Nullable JsonNode value) {
        throw new IllegalArgumentException("Only a display name and a workspace address are accepted.");
    }
}
