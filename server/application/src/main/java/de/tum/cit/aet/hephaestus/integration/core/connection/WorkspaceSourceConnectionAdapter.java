package de.tum.cit.aet.hephaestus.integration.core.connection;

import de.tum.cit.aet.hephaestus.integration.core.events.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.integration.core.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.integration.core.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceSourceConnection;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

@Component
class WorkspaceSourceConnectionAdapter implements WorkspaceSourceConnection {
    private final ConnectionService connections;
    private final IdentityProviderLookup identityProviders;

    WorkspaceSourceConnectionAdapter(ConnectionService connections, IdentityProviderLookup identityProviders) {
        this.connections = connections;
        this.identityProviders = identityProviders;
    }

    @Override
    public Optional<IntegrationKind> activeKind(long workspaceId) {
        return connections.findActiveProviderKind(workspaceId);
    }

    @Override
    public boolean credentialRefused(long workspaceId) {
        return Stream.of(IntegrationKind.GITHUB, IntegrationKind.GITLAB)
                .flatMap(kind -> connections.findActive(workspaceId, kind).stream())
                .anyMatch(connection -> connection.getAttentionProblem() == Problem.CREDENTIAL_REVOKED);
    }

    @Override
    public Optional<Long> appInstallationId(long workspaceId) {
        return connections.findActiveGitHubAppConfig(workspaceId).map(ConnectionConfig.GitHubAppConfig::installationId);
    }

    @Override
    public Optional<SourceInstance> activeInstance(long workspaceId) {
        var kind = connections.findActiveProviderKind(workspaceId).orElse(null);
        if (kind == IntegrationKind.GITHUB) {
            return connections
                    .findActiveGitHubAppConfig(workspaceId)
                    .map(config -> Objects.requireNonNullElse(config.serverUrl(), "https://github.com"))
                    .or(() -> connections
                            .findActiveGitHubPatConfig(workspaceId)
                            .map(config -> Objects.requireNonNullElse(config.serverUrl(), "https://github.com")))
                    .map(url -> new SourceInstance(IntegrationKind.GITHUB, url));
        }
        if (kind == IntegrationKind.GITLAB) {
            return connections
                    .findActiveGitLabConfig(workspaceId)
                    .map(config -> new SourceInstance(
                            IntegrationKind.GITLAB,
                            Objects.requireNonNullElse(config.serverUrl(), "https://gitlab.com")));
        }
        return Optional.empty();
    }

    @Override
    public Optional<Long> activeIdentityProviderId(long workspaceId) {
        return activeInstance(workspaceId)
                .flatMap(instance ->
                        identityProviders.findId(IdentityProviderType.from(instance.kind()), instance.serverUrl()));
    }

    @Override
    public SyncCredential syncCredential(long workspaceId) {
        var kind = connections.findActiveProviderKind(workspaceId);
        if (kind.isEmpty()) {
            return new SyncCredential.NotNeeded();
        }
        try {
            return switch (kind.get()) {
                case GITHUB ->
                    connections.findActiveGitHubPatConfig(workspaceId).isEmpty()
                            ? new SyncCredential.NotNeeded()
                            : bearer(workspaceId, IntegrationKind.GITHUB);
                case GITLAB -> bearer(workspaceId, IntegrationKind.GITLAB);
                case SLACK, OUTLINE, FIGMA -> new SyncCredential.NotNeeded();
            };
        } catch (CredentialUnreadableException e) {
            return new SyncCredential.Unreadable(e.connectionId(), e.kind());
        }
    }

    private SyncCredential bearer(long workspaceId, IntegrationKind kind) {
        boolean present = connections
                .findActiveBearerToken(workspaceId, kind)
                .map(BearerToken::token)
                .map(token -> !token.isBlank())
                .orElse(false);
        return present ? new SyncCredential.Present() : new SyncCredential.Missing(kind);
    }
}
