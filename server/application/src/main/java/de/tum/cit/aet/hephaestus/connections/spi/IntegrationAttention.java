package de.tum.cit.aet.hephaestus.connections.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.events.IntegrationAttentionChangedEvent;
import de.tum.cit.aet.hephaestus.connections.events.IntegrationAttentionChangedEvent.Problem;

/** Records connection problems and recoveries in the caller's transaction. */
public interface IntegrationAttention {
    void report(long connectionId, long workspaceId, Problem problem, boolean recovered);

    /** Preserve any other problem that the admin must address first. */
    void reportUnlessOther(long connectionId, long workspaceId, Problem problem, boolean recovered);

    /** Ignore a provider response if the stored token has changed since the request. */
    void observeCredential(IntegrationKind kind, long workspaceId, String token, boolean refused);

    boolean isCurrent(IntegrationAttentionChangedEvent event);
}
