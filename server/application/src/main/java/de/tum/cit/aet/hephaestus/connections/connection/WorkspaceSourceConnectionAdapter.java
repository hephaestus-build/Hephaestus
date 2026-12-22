package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.AuthMode;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.api.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnection;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.api.SourceCredentials;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
class WorkspaceSourceConnectionAdapter implements WorkspaceSourceConnection {
    private final SourceConnections sources;
    private final SourceCredentials credentials;
    private final IdentityProviderLookup identityProviders;
    private final ConnectionQueries connectionQueries;

    WorkspaceSourceConnectionAdapter(
            SourceConnections sources,
            SourceCredentials credentials,
            IdentityProviderLookup identityProviders,
            ConnectionQueries connectionQueries) {
        this.sources = sources;
        this.credentials = credentials;
        this.identityProviders = identityProviders;
        this.connectionQueries = connectionQueries;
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
                        && connection.state() == IntegrationState.ACTIVE);
    }

    @Override
    public SyncCredential syncCredential(long workspaceId) {
        var source = sources.findActive(workspaceId).orElse(null);
        if (source == null || source.authMode() != AuthMode.PERSONAL_ACCESS_TOKEN) {
            return new SyncCredential.NotNeeded();
        }
        try {
            boolean present = credentials
                    .findActiveBearerToken(workspaceId, source.kind())
                    .filter(bearer -> !bearer.token().isBlank())
                    .isPresent();
            return present ? new SyncCredential.Present() : new SyncCredential.Missing(source.kind());
        } catch (CredentialUnreadableException e) {
            return new SyncCredential.Unreadable(e.connectionId(), e.kind());
        }
    }
}
