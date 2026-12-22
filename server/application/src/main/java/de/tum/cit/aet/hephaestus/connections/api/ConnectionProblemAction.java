package de.tum.cit.aet.hephaestus.connections.api;

/** What ends a {@link ConnectionProblemType}. Every surface shows the action that the server offers. */
public enum ConnectionProblemAction {
    /** Store a new token on this connection. */
    REPLACE_TOKEN,
    /** Authorize again at the provider. */
    RECONNECT,
    RESTORE_AT_PROVIDER,
    /** Give the stored token the right to register webhooks. */
    GRANT_WEBHOOK_ACCESS,
    /** Only the operator of this server can fix it. */
    ASK_OPERATOR;
}
