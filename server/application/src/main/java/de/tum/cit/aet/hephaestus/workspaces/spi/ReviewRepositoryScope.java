package de.tum.cit.aet.hephaestus.workspaces.spi;

/**
 * Whether a workspace has a repository that its review scope covers. The module that indexes the monitored repositories
 * answers it, so workspace setup does not depend on that module.
 */
public interface ReviewRepositoryScope {
    /** True when the review scope covers at least one monitored repository of the workspace. */
    boolean hasInScope(long workspaceId);
}
