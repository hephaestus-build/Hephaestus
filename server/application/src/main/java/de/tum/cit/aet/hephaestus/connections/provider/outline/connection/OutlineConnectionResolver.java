package de.tum.cit.aet.hephaestus.connections.provider.outline.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentGrant;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentRequests;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.OutlineKeys;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
public class OutlineConnectionResolver implements DocumentRequests, OutlineKeys {
    private static final Logger log = LoggerFactory.getLogger(OutlineConnectionResolver.class);

    private final StoredConnectionQuery connections;
    private final StoredCredentials credentials;
    private final OutlineOriginPolicy originPolicy;
    private final ConnectionProblemRecorder recorder;

    @Override
    public List<Long> findActiveWorkspaceIds() {
        return connections.findActiveWorkspaceIds(IntegrationKind.OUTLINE);
    }

    @Override
    public DocumentGrant require(long workspaceId) {
        return findActive(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Outline connection", Long.toString(workspaceId)));
    }

    @Override
    public Optional<DocumentGrant> findActive(long workspaceId) {
        return active(workspaceId).map(OutlineConnectionResolver::grantOf);
    }

    @Override
    public Optional<DocumentGrant> find(WorkspaceConnectionRef ref) {
        if (!IntegrationKind.OUTLINE.equals(ref.kind())) return Optional.empty();
        return active(ref.workspaceId())
                .filter(connection -> connection.id() == ref.connectionId())
                .map(OutlineConnectionResolver::grantOf)
                .filter(grant -> ref.providerAccountId() == null
                        || ref.providerAccountId().equals(grant.teamId()));
    }

    private static DocumentGrant grantOf(StoredConnection connection) {
        var config = (OutlineConfig) connection.config();
        return new DocumentGrant(
                connection.workspaceId(),
                Objects.requireNonNull(config.teamId()),
                Objects.requireNonNull(config.serverUrl()),
                connection.fencingToken());
    }

    @Override
    public Optional<BearerToken> keyOf(DocumentGrant grant) {
        return Optional.ofNullable(credentials
                .require(grant.workspaceId(), grant.connection(), ConnectionPurpose.WORK)
                .token());
    }

    @Override
    public boolean isUsable(DocumentGrant grant) {
        try {
            return keyOf(grant).isPresent();
        } catch (ConnectionEndedException ended) {
            return false;
        }
    }

    @Override
    public boolean isCurrent(DocumentGrant grant) {
        return credentials.isCurrent(grant.workspaceId(), grant.connection(), ConnectionPurpose.WORK);
    }

    @Override
    public void requireCurrent(DocumentGrant grant) {
        credentials.requireCurrent(grant.workspaceId(), grant.connection(), ConnectionPurpose.WORK);
    }

    @Override
    public void observeKey(DocumentGrant grant, Instant askedAt, boolean refused) {
        try {
            recorder.observeCredential(grant.workspaceId(), grant.connection(), askedAt, refused);
        } catch (RuntimeException e) {
            // The next answer about this key brings the record again. It must not replace the answer of Outline.
            log.warn(
                    "Could not record whether Outline accepts a key: workspaceId={}, error={}",
                    grant.workspaceId(),
                    e.getClass().getSimpleName());
        }
    }

    /**
     * The subscription ID comes from the body of the delivery, so it costs one indexed read and never a scan of all
     * connections.
     */
    public Optional<DocumentGrant> forDelivery(String subscriptionId, @Nullable String route) {
        if (subscriptionId.isBlank() || route == null) return Optional.empty();
        var grant = connections
                .findActive(IntegrationKind.OUTLINE, WebhookSet.Target.SUBSCRIPTION, subscriptionId, route)
                .filter(this::admits)
                .map(OutlineConnectionResolver::grantOf)
                .filter(found -> originPolicy.allows(found.serverUrl()));
        if (grant.isEmpty()) {
            log.debug(
                    "outline.consumer: no usable connection has the subscription and the route of a delivery, dropping");
        }
        return grant;
    }

    /**
     * A dated deletion removes stored data without a call to Outline. The subscription and route must still belong to
     * an active connection, but the deletion works even if Outline refuses the key, the workspace is suspended or
     * the operator no longer allows the server.
     */
    public Optional<WorkspaceConnectionRef> forDeletion(String subscriptionId, @Nullable String route) {
        if (subscriptionId.isBlank() || route == null) return Optional.empty();
        return connections
                .findActive(IntegrationKind.OUTLINE, WebhookSet.Target.SUBSCRIPTION, subscriptionId, route)
                .filter(connection -> connection.config() instanceof OutlineConfig config && isNamed(config.teamId()))
                .map(connection -> new WorkspaceConnectionRef(
                        IntegrationKind.OUTLINE,
                        connection.workspaceId(),
                        ((OutlineConfig) connection.config()).teamId(),
                        connection.id()));
    }

    private Optional<StoredConnection> active(long workspaceId) {
        return connections.findActive(workspaceId, IntegrationKind.OUTLINE).filter(this::admits);
    }

    private boolean admits(StoredConnection connection) {
        return connection.config() instanceof OutlineConfig config
                && isNamed(config.teamId())
                && isNamed(config.serverUrl())
                && credentials.admits(connection, ConnectionPurpose.WORK);
    }

    private static boolean isNamed(@Nullable String value) {
        return value != null && !value.isBlank();
    }
}
