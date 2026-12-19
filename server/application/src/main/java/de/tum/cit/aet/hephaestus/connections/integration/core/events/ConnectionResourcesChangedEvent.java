package de.tum.cit.aet.hephaestus.connections.integration.core.events;

import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;

/**
 * A connection's choice of provider resources changed inside the publishing transaction, such as a stopped or resumed
 * GitLab project. Sync status listens after commit and tells open status views to reload the resources.
 */
public record ConnectionResourcesChangedEvent(long workspaceId, long connectionId, IntegrationKind kind) {}
