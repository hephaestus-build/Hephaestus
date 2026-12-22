package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import org.springframework.modulith.NamedInterface;

/** Takes the report that the inbox dispatched an event of a workspace's connection. It never throws. */
@FunctionalInterface
@NamedInterface(name = "spi", propagate = false)
public interface ProcessedEventListener {
    void recordEventProcessed(long workspaceId, IntegrationKind kind, String eventType);
}
