package de.tum.cit.aet.hephaestus.connections.event;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;

/** Erases stored deliveries for the module that owns their content. */
public interface StoredEvents {
    /**
     * Deletes every event of one provider resource, including leased events, in the caller's transaction.
     * Later write steps and completion are fenced by the event row and its lease epoch.
     */
    int deleteResource(long workspaceId, IntegrationKind provider, String resource);

    /**
     * Erases one provider's events that wait for a handler, and one producer's terminal copies. In a suspended workspace
     * the first ones would wait until its resume.
     */
    int deleteQueuedAndHandledByHeader(long workspaceId, IntegrationKind provider, String key, String value);
}
