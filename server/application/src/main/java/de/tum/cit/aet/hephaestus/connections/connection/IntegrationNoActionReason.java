package de.tum.cit.aet.hephaestus.connections.connection;

/** Why an admin of the workspace can do nothing with an integration for now. */
public enum IntegrationNoActionReason {
    /** Hephaestus still erases the data of an ended connection. It tries again by itself. */
    ERASING,
    /** This instance does not offer the integration. */
    NOT_ENABLED,
    /** Source control is chosen when the workspace is created. */
    CHOSEN_WITH_WORKSPACE,
    /** A problem stops the connection. The entry names it, with what ends it. */
    PROBLEM;
}
