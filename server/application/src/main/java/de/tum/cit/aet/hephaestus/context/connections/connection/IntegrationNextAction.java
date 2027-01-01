package de.tum.cit.aet.hephaestus.context.connections.connection;

/** What an admin of the workspace can do next with an integration. */
public enum IntegrationNextAction {
    CONNECT,
    /** The same source as before the disconnect, with a new credential. */
    RECONNECT,
    SYNC,
    /** {@link IntegrationNoActionReason} says why. */
    NONE;
}
