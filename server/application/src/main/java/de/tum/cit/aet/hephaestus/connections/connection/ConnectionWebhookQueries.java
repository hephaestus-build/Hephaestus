package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import org.springframework.modulith.NamedInterface;

/** The provider webhooks that a connection holds. */
@NamedInterface(name = "connection", propagate = false)
public interface ConnectionWebhookQueries {
    /** The stored webhooks of the connection in any state. A disconnected one keeps them until they are removed. */
    WebhookSet find(long workspaceId, long connectionId);
}
