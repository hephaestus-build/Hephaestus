package de.tum.cit.aet.hephaestus.connections.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;

/** Takes the report that the inbox dispatched an event of a workspace's connection. It never throws. */
@FunctionalInterface
public interface ProcessedEventListener {
    void recordEventProcessed(long workspaceId, IntegrationKind kind, String eventType);
}
