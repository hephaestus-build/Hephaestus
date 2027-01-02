package de.tum.cit.aet.hephaestus.context.entities.items.contract;

/**
 * What an agent may read for the workspace changed while it may run: a repository is no longer public, a Slack channel was paused or revoked, or an Outline collection was
 * paused or removed.
 */
public record AgentContextChangedEvent(long workspaceId) {}
