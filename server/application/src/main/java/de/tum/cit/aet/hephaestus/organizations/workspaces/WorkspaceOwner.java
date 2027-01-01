package de.tum.cit.aet.hephaestus.organizations.workspaces;

import org.jspecify.annotations.Nullable;

/** One standing owner of a workspace, or the workspace alone where it has none. */
public record WorkspaceOwner(Long workspaceId, @Nullable Long accountId) {}
