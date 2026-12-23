package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.time.Instant;
import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/** Records connection problems and recoveries. A write joins the caller's transaction, or commits on its own. */
@NamedInterface(name = "connection", propagate = false)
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

    /**
     * What the provider answered about the credential of {@code fencingToken}. An answer about an earlier credential changes
     * nothing. A call that began before the refusal was recorded does not end it.
     *
     * @param askedAt when the call began
     */
    void observeCredential(long workspaceId, ConnectionFencingToken fencingToken, Instant askedAt, boolean refused);

    boolean isCurrent(ConnectionProblemChangedEvent event);

    /** What ends the reported problem. It also answers for a connection that the provider ended. */
    Optional<ConnectionProblemAction> findAction(ConnectionProblemChangedEvent event);
}
