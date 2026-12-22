package de.tum.cit.aet.hephaestus.connections.api;

/** The provider hooks that a connection holds. */
public interface ConnectionHookQueries {
    /** The stored hooks of the connection in any state. A disconnected one keeps them until they are removed. */
    HookSet find(long workspaceId, long connectionId);
}
