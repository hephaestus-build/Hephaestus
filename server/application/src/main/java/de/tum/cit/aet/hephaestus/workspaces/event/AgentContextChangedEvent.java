package de.tum.cit.aet.hephaestus.workspaces.event;

/**
 * What an agent may read for the workspace changed while it may run: a repository was hidden from contributions or
 * shown again, a repository is no longer public, a Slack channel was paused or revoked, or an Outline collection was
 * paused or removed. A running Hephaestus turn drops what it staged ({@code ConversationLedgerEvents.ContextChanged}).
 */
public record AgentContextChangedEvent(long workspaceId) {}
