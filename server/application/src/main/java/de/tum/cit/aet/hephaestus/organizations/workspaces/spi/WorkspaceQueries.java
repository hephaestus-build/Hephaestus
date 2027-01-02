package de.tum.cit.aet.hephaestus.organizations.workspaces.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Workspace-owned snapshots; no returned value is a managed entity. */
public interface WorkspaceQueries {
    /** Includes inactive teams for their usage history. Personal spaces have no team report. */
    Optional<Long> findTeamId(String slug);

    Optional<ReviewWorkspace> findById(long workspaceId);

    Optional<ReviewWorkspace> findByIdForUpdate(long workspaceId);

    long countActiveTeamWorkspaces(List<Long> workspaceIds);

    @Nullable
    IdentityProviderType scmProviderType(long workspaceId);

    /** The organization whose teams and members the workspace shows. */
    Optional<Long> organizationId(long workspaceId);

    record ReviewWorkspace(WorkspaceContext context, boolean active, ReviewFeatures features) {
        public long id() {
            return context.id();
        }

        public String slug() {
            return context.slug();
        }
    }

    record ReviewFeatures(
            boolean practicesEnabled,
            boolean eventReviewsEnabled,
            boolean requestReviewsEnabled,
            boolean boardReviewsEnabled) {}
}
