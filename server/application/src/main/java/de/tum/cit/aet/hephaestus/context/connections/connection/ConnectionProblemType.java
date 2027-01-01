package de.tum.cit.aet.hephaestus.context.connections.connection;

import org.springframework.modulith.NamedInterface;

/**
 * What is wrong with a connection, as the database, the API and the emails name it. A connection can have several of
 * them at once. A page shows the first one in this order: the server cannot read the credential, then the provider
 * refuses, then live changes do not arrive. A problem of only some projects comes after the others.
 */
@NamedInterface(name = "connection", propagate = false)
public enum ConnectionProblemType {
    /** The server's keys do not open the stored credential. */
    CREDENTIAL_UNREADABLE,
    PROVIDER_SUSPENDED,
    /** The provider gives the installed app no token, although it did not suspend it. Each new token ends the problem. */
    PROVIDER_REFUSED,
    CREDENTIAL_REFUSED,
    /** Another connection holds the same token, so Hephaestus renews it for neither. */
    CREDENTIAL_SHARED,
    CREDENTIAL_EXPIRING,
    /**
     * Hephaestus could not confirm the webhooks, or those of some projects: the provider refused them or did not answer.
     * Changes there can arrive only with a sync.
     */
    WEBHOOK_UNAVAILABLE,
    /** The webhook sends its events to another public address of this server, so nothing replaces or removes it. */
    WEBHOOK_AT_OTHER_ADDRESS,
    /** The provider has a webhook but gets no answer from this server. */
    WEBHOOK_CONNECTION_ERROR,
    /** The provider has a webhook and this server answers it with an error. */
    WEBHOOK_HTTP_ERROR;

    /**
     * Whether Hephaestus offers no sync until the problem ends. A refused app keeps its sync, because only the next
     * request for a token shows that the refusal ended. A scheduled Outline sync still runs, and ends a refusal when Outline accepts the key
     * again. The other problems only delay changes, or warn before they do.
     */
    public boolean stopsSync() {
        return switch (this) {
            case CREDENTIAL_UNREADABLE, PROVIDER_SUSPENDED, CREDENTIAL_REFUSED -> true;
            case PROVIDER_REFUSED,
                    CREDENTIAL_SHARED,
                    CREDENTIAL_EXPIRING,
                    WEBHOOK_UNAVAILABLE,
                    WEBHOOK_AT_OTHER_ADDRESS,
                    WEBHOOK_CONNECTION_ERROR,
                    WEBHOOK_HTTP_ERROR -> false;
        };
    }
}
