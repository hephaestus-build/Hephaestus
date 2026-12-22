package de.tum.cit.aet.hephaestus.connections.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.events.IntegrationAttentionChangedEvent;
import de.tum.cit.aet.hephaestus.connections.events.IntegrationAttentionChangedEvent.Problem;

/** Records connection problems and recoveries. A write joins the caller's transaction, or commits on its own. */
public interface IntegrationAttention {
    void report(long connectionId, long workspaceId, Problem problem, boolean recovered);

    /** Keep any other problem, which the admin must address first. A recovery clears only {@code problem}. */
    void reportUnlessOther(long connectionId, long workspaceId, Problem problem, boolean recovered);

    /**
     * The provider ended this connection's access. The admins get this report also when a warning about the same
     * credential came first, because that warning did not say that the connection is gone.
     */
    void reportEnded(long connectionId, long workspaceId);

    /** Ignore a provider response if the stored token has changed since the request. */
    void observeCredential(IntegrationKind kind, long workspaceId, String token, boolean refused);

    boolean isCurrent(IntegrationAttentionChangedEvent event);
}
