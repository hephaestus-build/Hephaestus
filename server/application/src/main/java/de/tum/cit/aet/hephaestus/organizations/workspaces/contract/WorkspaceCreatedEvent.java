package de.tum.cit.aet.hephaestus.organizations.workspaces.contract;

/**
 * A team workspace was created. It is published inside the transaction that creates the workspace, before its
 * connection is written. A listener for {@code BEFORE_COMMIT} joins that transaction as its last step: its writes commit
 * with the workspace, and its failure undoes the workspace. It must not call a provider.
 */
public record WorkspaceCreatedEvent(long workspaceId) {}
