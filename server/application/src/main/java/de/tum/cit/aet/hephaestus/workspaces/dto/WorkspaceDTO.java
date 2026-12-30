package de.tum.cit.aet.hephaestus.workspaces.dto;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.workspaces.spi.ConnectedProvider;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(
        description =
                "A workspace as each of its members sees it. Its integrations catalog describes how its connections are set up")
public record WorkspaceDTO(
        @NonNull @Schema(description = "Unique identifier of the workspace")
        Long id,

        @NonNull @Schema(description = "URL-friendly identifier for the workspace", example = "my-workspace")
        String workspaceSlug,

        @NonNull @Schema(description = "Address of the workspace in the web app, a path on the instance host")
        String workspaceAddress,

        @NonNull @Schema(description = "Human-readable name of the workspace")
        String displayName,

        @NonNull @Schema(description = "Whether this workspace has enabled its public activity page")
        Boolean publicActivityEnabled,

        @NonNull @Schema(description = "Current lifecycle status of the workspace")
        WorkspaceStatus status,

        @Schema(
                description =
                        "When GitHub reported that the app installation of this workspace was uninstalled. The workspace"
                                + " stays suspended until the app is installed again on the same GitHub organization"
                                + " or personal account, or an owner deletes it. Null if it is not closed")
        @Nullable
        Instant closingAt,

        @Schema(
                description = "When the closed workspace is erased unless the app is installed again first. An owner"
                        + " sets it 30 days ahead and can cancel it. Null while no erasure is set")
        @Nullable
        Instant eraseAfter,

        @Schema(
                description =
                        "When an owner deleted the workspace, while Hephaestus is still finishing the deletion."
                                + " The workspace stays suspended until then, and nobody can stop it. Null if no owner deleted it")
        @Nullable
        Instant deletionRequestedAt,

        @Nullable @Schema(description = "Git provider account login associated with this workspace")
        String accountLogin,

        @Schema(description = "Integration kind backing this workspace (GITHUB or GITLAB)") @Nullable
        String kind,

        @Schema(description = "High-level git provider type for the workspace's SCM connection (null if none bound)")
        @Nullable
        IdentityProviderType providerType,

        @Schema(description = "Server URL of the workspace's SCM connection (null if none bound)") @Nullable
        String serverUrl,

        @NonNull @Schema(description = "Timestamp when the workspace was created")
        Instant createdAt,

        @NonNull @Schema(description = "Timestamp when the workspace was last updated")
        Instant updatedAt,

        @NonNull @Schema(description = "Whether practice reviews are on")
        Boolean practicesEnabled,

        @NonNull @Schema(description = "Whether automatic practice reviews triggered by PR events are enabled")
        Boolean practiceReviewEventEnabled,

        @NonNull @Schema(description = "Whether manual practice reviews triggered through a bot command are enabled")
        Boolean practiceReviewRequestEnabled,

        @NonNull
        @Schema(
                description =
                        "Whether reviews of boards are on. While they are on, an AI model can read the boards that members send.")
        Boolean boardReviewsEnabled,

        @NonNull Boolean hasRoster,
        @NonNull Boolean hasScmIdentity,

        @NonNull @Schema(description = "Activity source keys for which this member has one verified identity")
        List<String> ownActivitySources) {
    public static WorkspaceDTO from(
            Workspace workspace,
            ConnectedProvider.@Nullable Provider source,
            String workspaceAddress,
            boolean hasRoster,
            boolean hasScmIdentity,
            List<String> ownActivitySources) {
        var kind = source == null ? null : source.kind();
        return new WorkspaceDTO(
                workspace.getId(),
                workspace.getWorkspaceSlug(),
                workspaceAddress,
                workspace.getDisplayName(),
                workspace.getPublicActivityEnabled(),
                workspace.getStatus(),
                workspace.getClosingAt(),
                workspace.getEraseAfter(),
                workspace.getDeletionRequestedAt(),
                workspace.getAccountLogin(),
                kind == null ? null : kind.name(),
                kind == null ? null : kind.scmProviderType(),
                source == null ? null : source.serverUrl(),
                workspace.getCreatedAt(),
                workspace.getUpdatedAt(),
                workspace.getFeatures().getPracticesEnabled(),
                workspace.getFeatures().getPracticeReviewEventEnabled(),
                workspace.getFeatures().getPracticeReviewRequestEnabled(),
                workspace.getFeatures().getBoardReviewsEnabled(),
                hasRoster,
                hasScmIdentity,
                ownActivitySources);
    }
}
