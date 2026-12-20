package de.tum.cit.aet.hephaestus.connections.events;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;

/** The stored bearer credential changed; contains no credential material. */
public record ConnectionCredentialsReplacedEvent(long connectionId, long workspaceId, IntegrationKind kind) {}
