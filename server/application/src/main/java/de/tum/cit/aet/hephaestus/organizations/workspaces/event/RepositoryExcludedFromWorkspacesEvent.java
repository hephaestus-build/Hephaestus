package de.tum.cit.aet.hephaestus.organizations.workspaces.event;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;

/**
 * Asks every workspace to give up a repository now. Published after the change commits. Each workspace gives it up in
 * a transaction of its own, so one failure keeps no other workspace holding it. It is safe to publish again: a
 * repository that no workspace monitors or holds changes nothing.
 *
 * @param nativeId the provider's own ID at {@code serverUrl}. A name is no proof, because another repository can take it
 */
public record RepositoryExcludedFromWorkspacesEvent(IntegrationKind kind, String serverUrl, long nativeId) {}
