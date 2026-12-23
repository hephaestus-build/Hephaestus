package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import org.springframework.modulith.NamedInterface;

/** The stored bearer credential changed; contains no credential material. */
@NamedInterface(name = "connection", propagate = false)
public record ConnectionCredentialsReplacedEvent(long connectionId, long workspaceId, IntegrationKind kind) {}
