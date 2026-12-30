package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.platform.web.ReadableName;
import de.tum.cit.aet.hephaestus.workspaces.validation.ScmServerUrl;
import de.tum.cit.aet.hephaestus.workspaces.validation.WorkspaceSlug;
import de.tum.cit.aet.hephaestus.workspaces.validation.WorkspaceSlugValidator;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * DTO for creating a new workspace.
 *
 * <p>The workspace reads its work with {@code accessToken}. Which fields a {@code kind} allows is for its tool to say, so
 * {@code WorkspaceCreationService} asks it. Between its fields, this record compares only the choice of projects with
 * the project IDs. An installation of the GitHub App starts its workspace without this request.
 */
@Schema(description = "Request to create a new workspace")
public record CreateWorkspaceRequestDTO(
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
        String displayName,

        @NotBlank(message = "Account login is required")
        @Size(max = 255, message = "Account login must not exceed 255 characters")
        @Schema(description = "Organization or user login, or full group path", example = "my-org")
        @Nullable
        String accountLogin,

        @Positive(message = "Account ID must be positive")
        @Schema(
                description =
                        "For a tool that supports group IDs. The ID of the group. If it is given, it decides which group the workspace follows, and the workspace takes the present path of that group. Without it, accountLogin decides.",
                requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        @Nullable
        Long accountId,

        @NotNull(message = "Integration kind is required")
        @Schema(
                description =
                        "The source control provider that the workspace reads its work from. The server refuses any other kind.")
        IntegrationKind kind,

        @NotBlank(message = "Access token is required")
        @Size(max = 512, message = "Access token must not exceed 512 characters")
        @Schema(
                description = "An access token for this account. The server encrypts the token before it stores it.",
                example = "glpat-...")
        @Nullable
        String accessToken,

        @Schema(
                description =
                        "The configured server for this tool. Omit this field to use that server. Hephaestus refuses any other server.",
                example = "https://git.example.com")
        @Nullable
        @ScmServerUrl
        String serverUrl,

        @Schema(
                description =
                        "For tools that allow a choice of projects. ALL monitors every project of the group, including ones created later; SELECTED monitors only selectedProjectIds. Omitted means ALL.",
                requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        @Nullable
        RepositorySelection repositorySelection,

        @Schema(
                description =
                        "Project IDs to monitor. Required, and only allowed, when repositorySelection is SELECTED. The server checks each with the token.",
                requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        @Nullable
        List<@NotNull @Positive Long> selectedProjectIds) {
    boolean hasRepositorySelection() {
        return repositorySelection != null;
    }

    @AssertTrue(message = "Choose all projects without project IDs, or choose SELECTED with at least one project ID.")
    @Schema(hidden = true)
    private boolean isRepositorySelectionConsistent() {
        return hasConsistentRepositorySelection();
    }

    @Override
    public String toString() {
        return "CreateWorkspaceRequestDTO[workspaceSlug=" + workspaceSlug + ", accountLogin=" + accountLogin + ", kind="
                + kind + ", accessToken=***, serverUrl=" + serverUrl + "]";
    }

    /**
     * Whether the selection fields agree: the request has project IDs exactly when it chooses {@code SELECTED}, and every
     * ID is positive. Workspace creation applies this rule to in-process callers too, which bean validation does not
     * reach.
     */
    public boolean hasConsistentRepositorySelection() {
        if (repositorySelection != RepositorySelection.SELECTED) {
            return selectedProjectIds == null;
        }
        return selectedProjectIds != null
                && !selectedProjectIds.isEmpty()
                && selectedProjectIds.stream().allMatch(id -> id != null && id > 0);
    }
}
