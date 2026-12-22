package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.AuthMode;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnection;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnection.Health;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.SourceConnectionRow;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turns the stored row of a GitHub or GitLab connection into the one record that the rest of the server reads. It reads
 * columns and no entity, so a caller that waited for the row sees what was committed meanwhile.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
class SourceConnectionReader implements SourceConnections {
    /** A workspace has at most one active connection of these kinds: {@code uq_connection_one_active_scm_per_workspace}. */
    static final List<IntegrationKind> SOURCE_KINDS = Stream.of(IntegrationKind.values())
            .filter(kind -> kind.family() == IntegrationFamily.SCM)
            .toList();

    static final String TWO_ACTIVE =
            "This workspace has active GitHub and GitLab connections, which Hephaestus does not support. Ask your instance operator to fix it.";

    private final ConnectionRepository connections;

    @Override
    public Optional<SourceConnection> findActive(long workspaceId) {
        return onlyActive(connections.findSourceConnections(workspaceId, null, SOURCE_KINDS))
                .flatMap(SourceConnectionReader::toSource);
    }

    @Override
    public Optional<SourceConnection> find(long workspaceId, long connectionId) {
        return connections.findSourceConnections(workspaceId, connectionId, SOURCE_KINDS).stream()
                .findFirst()
                .flatMap(SourceConnectionReader::toSource);
    }

    /** Two active source connections are corrupt data. No read may choose one of them. */
    static <T> Optional<T> onlyActive(List<T> active) {
        if (active.size() > 1) {
            throw new IllegalStateException(TWO_ACTIVE);
        }
        return active.stream().findFirst();
    }

    static Optional<SourceConnection> toSource(Connection connection) {
        return toSource(new SourceConnectionRow(
                connection.getId(),
                connection.getKind(),
                connection.getState(),
                connection.getLifecycleGeneration(),
                connection.getCredentialsGeneration(),
                connection.getVersion(),
                connection.getConfig(),
                connection.getInstanceKey(),
                connection.getAttentionProblem()));
    }

    /** Empty for a row whose settings belong to another provider: it grants no source. */
    private static Optional<SourceConnection> toSource(SourceConnectionRow row) {
        if (Connection.kindOf(row.config()) != row.kind()) return Optional.empty();
        return switch (row.config()) {
            // The provider registers the webhook with the installation.
            case ConnectionConfig.GitHubAppConfig app ->
                Optional.of(source(
                        row, AuthMode.INSTALLATION_APP, app.serverUrl(), app.installationId(), null, true, false));
            // A person can register a webhook for a token connection, and Hephaestus does not hear of it.
            case ConnectionConfig.GitHubPatConfig pat ->
                Optional.of(source(row, AuthMode.PERSONAL_ACCESS_TOKEN, pat.serverUrl(), null, null, null, false));
            case ConnectionConfig.GitLabConfig group ->
                Optional.of(source(
                        row,
                        AuthMode.PERSONAL_ACCESS_TOKEN,
                        group.serverUrl(),
                        null,
                        group.gitlabGroupId(),
                        group.gitlabWebhookId() != null || !group.projectHooks().isEmpty(),
                        group.webhookFailure() != null));
            default -> Optional.empty();
        };
    }

    private static SourceConnection source(
            SourceConnectionRow row,
            AuthMode authMode,
            @Nullable String configuredUrl,
            @Nullable Long installationId,
            @Nullable Long groupId,
            @Nullable Boolean webhookRegistered,
            boolean webhookFailed) {
        String serverUrl = Objects.requireNonNull(configuredUrl, "A source connection names its server");
        return new SourceConnection(
                new ConnectionGrant(row.id(), row.kind(), row.lifecycleGeneration(), row.credentialsGeneration()),
                row.state(),
                row.version(),
                authMode,
                serverUrl,
                ScmOrigin.of(serverUrl).orElse(null),
                installationId,
                groupId,
                row.instanceKey(),
                new Health(
                        row.attentionProblem() == Problem.CREDENTIAL_REVOKED,
                        row.attentionProblem() == Problem.PROVIDER_SUSPENDED,
                        webhookRegistered,
                        webhookFailed));
    }
}
