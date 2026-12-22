package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import org.springframework.modulith.NamedInterface;

/** Records that a provider ended a connection on its own side. The workspace keeps its data. */
@NamedInterface(name = "connection", propagate = false)
public interface ProviderUninstalls {
    /**
     * Ends the workspace's connection to this account at the provider. A connection that already ended stays as it is.
     *
     * @return whether this call ended an active connection; a repeated report did not
     */
    boolean record(
            long workspaceId,
            IntegrationKind kind,
            String providerAccountId,
            String eventType,
            String correlationId,
            String detail);
}
