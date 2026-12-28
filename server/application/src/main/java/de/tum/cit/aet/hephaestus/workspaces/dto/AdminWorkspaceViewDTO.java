package de.tum.cit.aet.hephaestus.workspaces.dto;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.counts.ShownCount;
import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Metadata-only view of a workspace for the instance-admin overview. DELIBERATELY excludes any tenant
 * content (member lists, repo names, etc.): an instance admin sees the shape of a workspace, and never a person's
 * private content (ADR 0164). Owner is the longest-standing owner whose account is
 * active.
 */
@Schema(description = "Metadata-only workspace summary for the instance-admin overview")
public record AdminWorkspaceViewDTO(
        @NonNull Long id,
        @NonNull String workspaceSlug,
        @NonNull String displayName,
        @NonNull WorkspaceStatus status,

        @Schema(description = "When the workspace closed because its GitHub App was uninstalled. Absent otherwise")
        @Nullable
        Instant closingAt,

        @Nullable String accountLogin,
        @Nullable IdentityProviderType providerType,
        @Nullable String ownerLogin,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Whether the workspace has a current owner whose account is active. An instance admin"
                        + " appoints one where it has none")
        boolean hasOwner,

        @Schema(
                implementation = Integer.class,
                description = "Members the workspace's member list shows. Absent for 1 to 4")
        @Nullable
        ShownCount memberCount,

        @NonNull Instant createdAt) {}
