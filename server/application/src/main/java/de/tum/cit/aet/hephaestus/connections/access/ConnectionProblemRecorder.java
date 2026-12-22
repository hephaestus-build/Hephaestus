package de.tum.cit.aet.hephaestus.connections.access;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.ConnectionProblemAction;
import de.tum.cit.aet.hephaestus.connections.ConnectionProblemChangedEvent;
import de.tum.cit.aet.hephaestus.connections.ConnectionProblemType;
import java.util.Optional;

/** Records connection problems and recoveries. A write joins the caller's transaction, or commits on its own. */
public interface ConnectionProblemRecorder {
    /** Reports one problem or its end. The other problems of the connection stay as they are. */
    void report(long connectionId, long workspaceId, ConnectionProblemType problem, boolean recovered);

    /**
     * The provider ended this connection's access. The admins get this report also when a warning about the same
     * credential came first, because that warning did not say that the connection is gone.
     */
    void reportEnded(long connectionId, long workspaceId);

    /** Ignore a provider response if the stored token has changed since the request. */
    void observeCredential(IntegrationKind kind, long workspaceId, String token, boolean refused);

    boolean isCurrent(ConnectionProblemChangedEvent event);

    /** What ends the reported problem. It also answers for a connection that the provider ended. */
    Optional<ConnectionProblemAction> findAction(ConnectionProblemChangedEvent event);
}
