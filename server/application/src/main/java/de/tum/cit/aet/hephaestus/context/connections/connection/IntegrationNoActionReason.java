package de.tum.cit.aet.hephaestus.context.connections.connection;

/** Why an admin of the workspace can do nothing with an integration for now. */
public enum IntegrationNoActionReason {
    /** Hephaestus still erases the data of an ended connection. It tries again by itself. */
    ERASING,
    /** This connection ended, and the workspace has another one of a tool that allows only one. */
    OTHER_CONNECTED,
    /** This instance does not offer the integration. */
    NOT_ENABLED,
    /** An admin must allow or enable the app that this connection uses. */
    APP_UNAVAILABLE,
    /** An admin paused the connection. The same page resumes it. */
    PAUSED,
    /** A problem stops the connection. The entry names it, with what ends it. */
    PROBLEM;
}
