package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.WorkspaceApps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Source-only people need a namespace even when nobody logs in through that provider. */
@Component
@RequiredArgsConstructor
public class SourceProviderNamespaces {
    private final PersonDataCopyFence copies;
    private final IdentityProviderLookup.Registration registration;
    private final IdentityProviderLookup servers;
    private final ObjectProvider<WorkspaceApps> apps;

    @Transactional(propagation = Propagation.MANDATORY)
    public long appServer(Connection connection) {
        var kind = connection.getKind();
        var server = connection.getConfig().sourceServer(kind).orElseThrow();
        return apps.getObject()
                .server(
                        connection.getWorkspaceId(),
                        kind,
                        Objects.requireNonNull(connection.getAppId()),
                        server.value())
                .orElseThrow(() -> new IllegalStateException("The selected app cannot serve this connection."));
    }

    /**
     * Waits for the copy fence that {@link #ensure} takes. A caller that may register a namespace, such as a connection
     * activation, calls this before it locks a workspace or connection row. The copy fence comes before every row, in
     * the order that {@code ProviderSyncLocks} states.
     * An erasure admission holds the copy fence while it waits for a person's key, and a member sync holds that key while
     * it waits for the connection, so a connection held first can close a cycle with them.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdBeforeConnection() {
        copies.holdForCapture();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public @Nullable Long ensure(IntegrationKind kind, ConnectionConfig config) {
        if (kind.providerType() == null) {
            kind.requireDeclared();
            if (config.sourceOrigin(kind).isEmpty())
                throw new IllegalStateException("An active source requires its exact server");
            return null;
        }
        var namespace = config.sourceNamespace(kind)
                .orElseThrow(() -> new IllegalStateException("An active source requires its exact provider instance"));
        registration.ensureSource(namespace);
        return servers.findId(Objects.requireNonNull(kind.providerType()), namespace.serverUrl())
                .orElseThrow();
    }
}
