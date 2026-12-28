package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Workspace-owned snapshots; no returned value is a managed entity. */
public interface WorkspaceQueries {
    Optional<ReviewWorkspace> findById(long workspaceId);

    Optional<ReviewWorkspace> findByIdForUpdate(long workspaceId);

    long countActiveTeamWorkspaces(List<Long> workspaceIds);

    List<RepositoryTarget> reviewRepositoryTargets(long workspaceId);

    @Nullable
    IdentityProviderType scmProviderType(long workspaceId);

    Optional<PublishedWorkspace> publicActivityWorkspace(String slug);

    /** The organization whose teams and members the workspace shows. */
    Optional<Long> organizationId(long workspaceId);

    record PublishedWorkspace(
            long id, String displayName, boolean contributorsWithoutAccount, boolean allowSearchEngines) {}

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

    record RepositoryTarget(long repositoryMonitorId, List<String> baseBranches) {
        public RepositoryTarget {
            baseBranches = List.copyOf(baseBranches);
        }
    }
}
