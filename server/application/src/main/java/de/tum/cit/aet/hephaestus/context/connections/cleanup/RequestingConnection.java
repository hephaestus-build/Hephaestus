package de.tum.cit.aet.hephaestus.context.connections.cleanup;

/**
 * The connection that requests a removal or a registration, as it was at that moment. A registration is adopted only
 * while the connection still has these generations and this version.
 */
public record RequestingConnection(
        long workspaceId, long connectionId, long lifecycleGeneration, long credentialsGeneration, long version) {}
