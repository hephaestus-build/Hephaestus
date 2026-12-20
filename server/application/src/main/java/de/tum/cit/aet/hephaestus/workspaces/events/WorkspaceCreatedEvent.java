package de.tum.cit.aet.hephaestus.workspaces.events;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;

/**
 * Fired after {@code PatWorkspaceService.createWorkspace} commits the
 * new workspace row. Vendor adapters subscribe to kick off their async bootstrap
 * flows (GitLab: group discovery + webhook registration). Subscribers MUST be
 * fire-and-forget — the HTTP response has already been sent.
 */
public record WorkspaceCreatedEvent(long workspaceId, IntegrationKind kind) {}
