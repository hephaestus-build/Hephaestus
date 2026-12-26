package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.InstallationFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.WorkspaceConfigRow;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceKinds;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

@Component
class WorkspaceSourceConnectionAdapter implements WorkspaceSourceConnection, WorkspaceSourceKinds {
    private final ActiveConnections sources;
    private final IdentityProviderLookup identityProviders;
    private final ConnectionQueries connectionQueries;
    private final ConnectionRepository connections;

    WorkspaceSourceConnectionAdapter(
            ActiveConnections sources,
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
        return sources.findActive(workspaceId).map(ActiveConnection::kind);
    }

    @Override
    public Map<Long, IntegrationKind> activeKinds(Collection<Long> workspaceIds) {
        var active = connections.findActiveWorkspaceConfigs(workspaceIds, SourceConnectionReader.SOURCE_KINDS).stream()
                .collect(Collectors.groupingBy(WorkspaceConfigRow::workspaceId));
        var kinds = new HashMap<Long, IntegrationKind>();
        active.forEach((workspaceId, rows) -> SourceConnectionReader.onlyActive(rows)
                .filter(row ->
                        SourceConnectionReader.access(row.kind(), row.config()).isPresent())
                .ifPresent(row -> kinds.put(workspaceId, row.kind())));
        return kinds;
    }

    @Override
    public Optional<SyncPause> syncPause(long workspaceId) {
        return sources.findActive(workspaceId).flatMap(source -> {
            if (source.has(ConnectionProblemType.PROVIDER_SUSPENDED)) return Optional.of(SyncPause.PROVIDER_SUSPENDED);
            return source.has(ConnectionProblemType.CREDENTIAL_REFUSED)
                    ? Optional.of(SyncPause.CREDENTIAL_REFUSED)
                    : Optional.empty();
        });
    }

    @Override
    public Optional<Long> appInstallationId(long workspaceId) {
        return sources.findActive(workspaceId).flatMap(InstallationFacts::installationOf);
    }

    @Override
    public Optional<SourceInstance> activeInstance(long workspaceId) {
        return sources.findActive(workspaceId).map(source -> new SourceInstance(source.kind(), source.serverUrl()));
    }

    @Override
    public Optional<Long> activeIdentityProviderId(long workspaceId) {
        return activeInstance(workspaceId)
                .flatMap(instance -> identityProviders.findId(instance.kind().scmProviderType(), instance.serverUrl()));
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
