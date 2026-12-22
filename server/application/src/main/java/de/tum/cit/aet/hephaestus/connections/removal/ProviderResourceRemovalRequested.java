package de.tum.cit.aet.hephaestus.connections.removal;

import java.util.UUID;

/** A durable wake contains only a removal key, never a credential or provider payload. */
public record ProviderResourceRemovalRequested(UUID operationId) {}
