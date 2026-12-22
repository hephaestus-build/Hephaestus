package de.tum.cit.aet.hephaestus.workspaces.event;

/**
 * The workspace stopped or resumed a repository inside the publishing transaction. Sync status listens after commit
 * and tells open status views to reload the resources.
 */
public record StoppedRepositoriesChangedEvent(long workspaceId) {}
