package de.tum.cit.aet.hephaestus.connections;

/** The provider webhooks that a connection holds. */
public interface ConnectionWebhookQueries {
    /** The stored webhooks of the connection in any state. A disconnected one keeps them until they are removed. */
    WebhookSet find(long workspaceId, long connectionId);
}
