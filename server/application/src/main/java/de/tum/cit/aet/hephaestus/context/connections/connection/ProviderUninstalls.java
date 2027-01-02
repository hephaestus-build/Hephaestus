package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import java.time.Instant;

/** The adapter of a tool reports here that the provider ended a connection on its own side. Connection decides. */
public interface ProviderUninstalls {
    /**
     * Ends the workspace's connection to this account at the provider. A connection that already ended stays as it is.
     * The workspace keeps its data, except copies that a listener withdraws when access ends.
     *
     * @return whether this call ended an active connection; a repeated report did not
     */
    boolean record(
            long workspaceId,
            IntegrationKind kind,
            long connectionId,
            String providerAccountId,
            String eventType,
            String correlationId,
            String detail);

    /**
     * The provider no longer accepts the credential that {@code refused} names. A reconnect after that answer changes
     * the credential, so this compares it under the row lock and asks the caller to check again. The credential goes now,
     * and the local data stays until {@code eraseAfter}.
     *
     * @return whether this call ended the connection
     */
    boolean recordRefusedCredential(
            long workspaceId, ConnectionFencingToken refused, Report report, Instant eraseAfter);

    /** A notice of the provider that ended nothing, for the history. In the transaction that decided it. */
    void recordUnconfirmed(long workspaceId, long connectionId, String detail);

    record Report(String eventType, String correlationId, String detail) {}
}
