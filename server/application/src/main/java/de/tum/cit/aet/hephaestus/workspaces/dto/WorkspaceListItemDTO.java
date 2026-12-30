package de.tum.cit.aet.hephaestus.workspaces.dto;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceListData;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "Summary information about a workspace for list views")
public record WorkspaceListItemDTO(
        @NonNull @Schema(description = "Unique identifier of the workspace")
        Long id,

        @NonNull @Schema(description = "URL-friendly identifier for the workspace", example = "my-workspace")
        String workspaceSlug,

        @NonNull @Schema(description = "Address of the workspace in the web app, a path on the instance host")
        String workspaceAddress,

        @NonNull @Schema(description = "Human-readable name of the workspace")
        String displayName,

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

        @NonNull @Schema(description = "Timestamp when the workspace was created")
        Instant createdAt,

        @NonNull @Schema(description = "Whether practice reviews are on")
        Boolean practicesEnabled,

        @NonNull
        @Schema(
                description = "Whether the public activity page is live: the instance allows it and the workspace"
                        + " turned it on")
        Boolean publishesPublicActivity,

        @NonNull
        @Schema(
                description = "Whether you are the workspace's only owner whose account is active, so it has no such"
                        + " owner after you delete your account")
        Boolean onlyOwner,

        @NonNull
        @Schema(
                description = "Hosts that a link in model-written text may point to in this workspace: Hephaestus and"
                        + " the workspace's providers. A host that starts with a dot also allows its subdomains."
                        + " Any other link shows as text.")
        Set<String> linkHosts,

        @NonNull List<ProviderReference> sites,

        @NonNull
        @Schema(description = "Active repository sources for the activity selector. These grant no browser access.")
        List<ProviderReference> activitySources,

        @NonNull List<ProviderReference> workSources) {
    public static WorkspaceListItemDTO from(
            WorkspaceListData workspace,
            String workspaceAddress,
            boolean instanceAllowsPublicActivity,
            boolean onlyOwner,
            Set<String> linkHosts,
            List<ProviderReference> sites,
            List<ProviderReference> activitySources,
            List<ProviderReference> workSources) {
        return new WorkspaceListItemDTO(
                workspace.id(),
                workspace.workspaceSlug(),
                workspaceAddress,
                workspace.displayName(),
                workspace.status(),
                workspace.closingAt(),
                workspace.eraseAfter(),
                workspace.deletionRequestedAt(),
                workspace.accountLogin(),
                workspace.createdAt(),
                workspace.practicesEnabled(),
                instanceAllowsPublicActivity
                        && workspace.status() == WorkspaceStatus.ACTIVE
                        && Boolean.TRUE.equals(workspace.publicActivityEnabled()),
                onlyOwner,
                linkHosts,
                sites,
                activitySources,
                workspace.status() == WorkspaceStatus.ACTIVE ? workSources : List.of());
    }
}
