package de.tum.cit.aet.hephaestus.workspaces.dto;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.web.ReadableName;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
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
 * <p>Supports PAT-backed GitHub and GitLab workspaces. {@code kind} discriminates;
 * {@code accessToken} carries the PAT (encrypted at rest by the registry);
 * {@code serverUrl} is optional for self-hosted instances. GitHub App workspaces are
 * provisioned automatically from their GitHub App installation, not via this endpoint. A GitLab workspace
 * monitors every project of its group unless {@code repositorySelection} is {@code SELECTED}.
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
        @Schema(description = "Git provider account login (GitHub org/user or GitLab group path)", example = "my-org")
        @Nullable
        String accountLogin,

        @Positive(message = "Account ID must be positive")
        @Schema(
                description =
                        "GitLab only. The ID of the group. If it is given, it decides which group the workspace follows, and the workspace takes the present path of that group. Without it, accountLogin decides.",
                requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        @Nullable
        Long accountId,

        @NotNull(message = "Integration kind is required")
        @Schema(
                description = "Integration kind to provision. SLACK flows through OAuth, not this endpoint.",
                allowableValues = {"GITHUB", "GITLAB"},
                example = "GITLAB")
        IntegrationKind kind,

        @NotBlank(message = "Access token is required")
        @Size(max = 512, message = "Access token must not exceed 512 characters")
        @Schema(
                description = "A GitLab access token or a GitHub personal access token. Stored encrypted at rest.",
                example = "glpat-...")
        @Nullable
        String accessToken,

        @Schema(
                description =
                        "The server that this instance reads: https://github.com for GitHub, or its default GitLab instance. Used when omitted; any other server is refused.",
                example = "https://gitlab.example.com")
        @Nullable
        @ScmServerUrl
        String serverUrl,

        @Schema(
                description =
                        "GitLab only. ALL monitors every project of the group, including ones created later; SELECTED monitors only selectedProjectIds. Omitted means ALL.",
                requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        @Nullable
        RepositorySelection repositorySelection,

        @Schema(
                description =
                        "GitLab project IDs to monitor. Required, and only allowed, when repositorySelection is SELECTED. The server checks each with the token.",
                requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        @Nullable
        List<@NotNull @Positive Long> selectedProjectIds) {
    @AssertTrue(message = "kind must be GITHUB or GITLAB. Use OAuth to create a SLACK workspace.")
    @Schema(hidden = true)
    private boolean isKindSupported() {
        return kind == IntegrationKind.GITHUB || kind == IntegrationKind.GITLAB;
    }

    @AssertTrue(
            message = "Choose all projects without project IDs, or choose SELECTED with at least one project ID."
                    + " Only GitLab workspaces choose projects.")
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
     * Whether the selection fields agree: a GitHub request sends neither, a GitLab request sends project IDs exactly
     * when it chooses {@code SELECTED}, and every ID is positive. Workspace creation applies this rule to in-process
     * callers too, which bean validation does not reach.
     */
    public boolean hasConsistentRepositorySelection() {
        if (kind != IntegrationKind.GITLAB) {
            return repositorySelection == null && selectedProjectIds == null;
        }
        if (repositorySelection != RepositorySelection.SELECTED) {
            return selectedProjectIds == null;
        }
        return selectedProjectIds != null
                && !selectedProjectIds.isEmpty()
                && selectedProjectIds.stream().allMatch(id -> id != null && id > 0);
    }
}
