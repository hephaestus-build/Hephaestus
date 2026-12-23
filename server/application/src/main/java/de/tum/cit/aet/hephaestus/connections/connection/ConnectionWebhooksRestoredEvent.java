package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import org.springframework.modulith.NamedInterface;

/**
 * A webhook of the connection is confirmed after a time in which it was not. A delivery can be missing from that time, so
 * the owner of the data reads what changed from the provider.
 */
@NamedInterface(name = "connection", propagate = false)
public record ConnectionWebhooksRestoredEvent(long connectionId, long workspaceId, IntegrationKind kind) {}
