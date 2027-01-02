package de.tum.cit.aet.hephaestus.context.connections.connection;

/**
 * What allows a connection to become active. Only {@link ConnectionLifecycle} chooses it: from the result of a
 * strategy's check, never from what a caller says about its event.
 */
enum ConnectAuthority {
    /** The provider confirmed the instance and its credential for this request. */
    CHECKED_AT_PROVIDER,
    /** Enough for a new connection, not for one that ended. */
    NONE
}
