package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection;
import java.time.Instant;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
class WorkspaceSourceConnectionAdapter implements WorkspaceSourceConnection {
    private final SourceConnections sources;
    private final IdentityProviderLookup identityProviders;
    private final ConnectionQueries connectionQueries;
    private final ConnectionRepository connections;

    WorkspaceSourceConnectionAdapter(
            SourceConnections sources,
            IdentityProviderLookup identityProviders,
            ConnectionQueries connectionQueries,
            ConnectionRepository connections) {
        this.sources = sources;
        this.identityProviders = identityProviders;
        this.connectionQueries = connectionQueries;
        this.connections = connections;
    }

    @Override
    public Optional<IntegrationKind> activeKind(long workspaceId) {
        return sources.findActive(workspaceId).map(SourceConnection::kind);
    }

    @Override
    public boolean credentialRefused(long workspaceId) {
        return sources.findActive(workspaceId)
                .filter(source -> source.health().credentialRefused())
                .isPresent();
    }

    @Override
    public Optional<Long> appInstallationId(long workspaceId) {
        return sources.findActive(workspaceId).map(SourceConnection::installationId);
    }

    @Override
    public Optional<SourceInstance> activeInstance(long workspaceId) {
        return sources.findActive(workspaceId).map(source -> new SourceInstance(source.kind(), source.serverUrl()));
    }

    @Override
    public Optional<Long> activeIdentityProviderId(long workspaceId) {
        return activeInstance(workspaceId)
                .flatMap(instance ->
                        identityProviders.findId(IdentityProviderType.from(instance.kind()), instance.serverUrl()));
    }

    @Override
    public boolean syncsMembers(long workspaceId) {
        return connectionQueries.findByWorkspaceId(workspaceId).stream()
                .anyMatch(connection -> connection.kind().family() == IntegrationFamily.SCM
                        && connection.state() == ConnectionState.ACTIVE);
    }

    @Override
    public Optional<Instant> activeCreatedAt(long workspaceId) {
        return sources.findActive(workspaceId)
                .flatMap(source -> connections.findCreatedAt(source.connectionId(), workspaceId));
    }

    @Override
    public SyncCredential syncCredential(long workspaceId) {
        var source = sources.findActive(workspaceId).orElse(null);
        if (source == null || source.authMode() != AuthMode.ACCESS_TOKEN) {
            return new SyncCredential.NotNeeded();
        }
        try {
            return sources.hasToken(workspaceId, source.kind())
                    ? new SyncCredential.Present()
                    : new SyncCredential.Missing(source.kind());
        } catch (CredentialUnreadableException e) {
            return new SyncCredential.Unreadable(e.connectionId(), e.kind());
        }
    }
}
