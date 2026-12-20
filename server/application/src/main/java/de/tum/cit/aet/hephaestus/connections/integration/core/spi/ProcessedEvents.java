package de.tum.cit.aet.hephaestus.connections.integration.core.spi;

import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;

/** Takes the report that the inbox dispatched an event of a workspace's connection. It never throws. */
@FunctionalInterface
public interface ProcessedEvents {
    void recordEventProcessed(long workspaceId, IntegrationKind kind, String eventType);
}
