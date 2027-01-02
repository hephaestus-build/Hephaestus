package de.tum.cit.aet.hephaestus.context.connections.connection;

/** Whether the person who reads a removal can release it from this list, after they removed the resource themselves. */
public enum ProviderResourceCleanupRelease {
    AVAILABLE,
    /** The registration at the provider still runs. */
    REGISTERING,
    /** Only an instance admin releases a removal. */
    INSTANCE_ADMIN_ONLY,
    /** A connection still names the removal. An instance admin releases it on the page of that connection. */
    AT_CONNECTION;
}
