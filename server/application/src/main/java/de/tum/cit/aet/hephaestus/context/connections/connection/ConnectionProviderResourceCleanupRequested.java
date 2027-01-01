package de.tum.cit.aet.hephaestus.context.connections.connection;

/**
 * A disconnect committed, and the provider still holds what the connection created there. The connection keeps its
 * credential for at most the retention window. Durable identity remains until removal resolves. The connection's own row
 * says whether a removal is still pending, so a late delivery after a reconnect does nothing.
 */
public record ConnectionProviderResourceCleanupRequested(long connectionId, long workspaceId) {}
