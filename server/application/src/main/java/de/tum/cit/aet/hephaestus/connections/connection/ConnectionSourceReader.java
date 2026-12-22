package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.api.AuthMode;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionSources;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.SourceRow;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
class ConnectionSourceReader implements ConnectionSources {
    private static final Logger log = LoggerFactory.getLogger(ConnectionSourceReader.class);
    private final ConnectionRepository connections;

    @Override
    public Optional<GitHubSource> findActiveGitHub(long workspaceId) {
        return gitHub(workspaceId, null);
    }

    @Override
    public Optional<GitHubSource> findGitHub(long workspaceId, long connectionId) {
        return gitHub(workspaceId, connectionId);
    }

    private Optional<GitHubSource> gitHub(long workspaceId, @Nullable Long connectionId) {
        return connections.findSources(workspaceId, connectionId).stream()
                .flatMap(row -> switch (row.config()) {
                    case ConnectionConfig.GitHubAppConfig app ->
                        Stream.of(new GitHubSource(
                                row.id(),
                                AuthMode.INSTALLATION_APP,
                                app.installationId(),
                                Objects.requireNonNull(app.serverUrl()),
                                row.instanceKey()));
                    case ConnectionConfig.GitHubPatConfig pat ->
                        Stream.of(new GitHubSource(
                                row.id(),
                                AuthMode.PERSONAL_ACCESS_TOKEN,
                                null,
                                Objects.requireNonNull(pat.serverUrl()),
                                row.instanceKey()));
                    default -> Stream.empty();
                })
                .findFirst();
    }

    @Override
    public Optional<GitLabSource> findActiveGitLab(long workspaceId) {
        return connections.findSources(workspaceId, null).stream()
                .flatMap(row -> row.config() instanceof ConnectionConfig.GitLabConfig config
                        ? Stream.of(new GitLabSource(
                                row.id(),
                                config.gitlabGroupId(),
                                config.serverUrl(),
                                config.gitlabWebhookId() != null
                                        || !config.projectHooks().isEmpty(),
                                config.webhookFailure() != null,
                                row.attentionProblem() == Problem.CREDENTIAL_REVOKED))
                        : Stream.empty())
                .findFirst();
    }

    @Override
    public Optional<Long> findDisconnectedGitLabGroup(long workspaceId, String serverUrl) {
        return connections.findDisconnectedConfigs(workspaceId, serverUrl).stream()
                .filter(ConnectionConfig.GitLabConfig.class::isInstance)
                .map(config -> ((ConnectionConfig.GitLabConfig) config).gitlabGroupId())
                .findFirst();
    }

    @Override
    public boolean isCredentialRevoked(long workspaceId, long connectionId) {
        return connections.findAttentionProblem(workspaceId, connectionId).orElse(null) == Problem.CREDENTIAL_REVOKED;
    }

    @Override
    public List<OutlineSource> findActiveOutline(long workspaceId) {
        return connections.findSources(workspaceId, null).stream()
                .flatMap(row -> outline(workspaceId, row).stream())
                .toList();
    }

    @Override
    public Optional<OutlineSource> findOutline(long workspaceId, long connectionId) {
        return connections.findSources(workspaceId, connectionId).stream()
                .flatMap(row -> outline(workspaceId, row).stream())
                .findFirst();
    }

    private static Optional<OutlineSource> outline(long workspaceId, SourceRow row) {
        if (!(row.config() instanceof ConnectionConfig.OutlineConfig config)) return Optional.empty();
        return Optional.of(new OutlineSource(
                row.id(),
                workspaceId,
                row.state() == IntegrationState.ACTIVE,
                config.serverUrl(),
                row.outlineOrigin(),
                row.instanceKey(),
                config.webhookSubscriptionId() != null
                        && !config.webhookSubscriptionId().isBlank()));
    }

    @Override
    public Optional<OutlineSource> findOutlineSubscription(@Nullable String subscriptionId, @Nullable String route) {
        if (subscriptionId == null || subscriptionId.isBlank()) return Optional.empty();
        var matches = connections.findOutlineSubscriptionsBySubscriptionId(subscriptionId);
        if (matches.isEmpty()) return Optional.empty();
        // Reject duplicates before comparing routes. Never log the supplied subscription or route.
        if (matches.size() > 1) {
            log.error(
                    "Outline webhook subscription id matches {} ACTIVE connections — rejecting delivery; out-of-band fix required",
                    matches.size());
            return Optional.empty();
        }
        var match = matches.getFirst();
        String serverUrl = match.getServerUrl();
        String registered = match.getRoute();
        if (registered == null
                || registered.isBlank()
                || serverUrl == null
                || serverUrl.isBlank()
                || match.getWorkspaceId() == null) return Optional.empty();
        if (!registered.equals(route)) {
            log.warn("outline.consumer: delivery route does not match its subscription, dropping");
            return Optional.empty();
        }
        return Optional.of(new OutlineSource(
                match.getConnectionId(),
                match.getWorkspaceId(),
                true,
                serverUrl,
                match.getOrigin(),
                match.getTeamId(),
                true));
    }
}
