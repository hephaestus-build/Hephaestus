package de.tum.cit.aet.hephaestus.connections.cleanup;

import java.util.UUID;

/** A durable wake contains only a removal key, never a credential or provider payload. */
public record ProviderResourceCleanupRequested(UUID operationId) {}
