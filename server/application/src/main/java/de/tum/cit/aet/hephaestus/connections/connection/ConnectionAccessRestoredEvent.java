package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import org.springframework.modulith.NamedInterface;

/**
 * An active connection got a new credential in place of one that the provider refused or the server could not read. A
 * sync could fail in that time, so the owner of the data reads what changed. If the new credential made a check of the
 * webhooks due, that check ran first.
 */
@NamedInterface(name = "connection", propagate = false)
public record ConnectionAccessRestoredEvent(long connectionId, long workspaceId, IntegrationKind kind) {}
