package de.tum.cit.aet.hephaestus.connections.connection;

import org.springframework.modulith.NamedInterface;

/** What another module can ask about the webhooks of a connection. */
@NamedInterface(name = "connection", propagate = false)
public interface ConnectionWebhookQueries {
    /** Whether the connection stores a webhook. A disconnected one keeps its webhooks until they are removed. */
    boolean hasWebhook(long workspaceId, long connectionId);
}
