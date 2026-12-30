package de.tum.cit.aet.hephaestus.connections.integrations.outline.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.connections.contract.Connection;
import de.tum.cit.aet.hephaestus.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.client.OutlineKeys;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import java.time.Instant;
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
public class OutlineConnectionResolver implements OutlineKeys {
    private static final Logger log = LoggerFactory.getLogger(OutlineConnectionResolver.class);

    private final StoredConnectionQuery connections;
    private final StoredCredentials credentials;
    private final OutlineOriginPolicy originPolicy;
    private final ConnectionProblemRecorder recorder;

    public Access require(long workspaceId, long connectionId) {
        return findActive(workspaceId, connectionId)
                .orElseThrow(() -> new EntityNotFoundException("Outline connection", Long.toString(connectionId)));
    }

    /** For an address that names no connection. Several connections answer as none. */
    public Access requireOnly(long workspaceId) {
        return connections
                .findActive(workspaceId, IntegrationKind.OUTLINE)
                .map(connection -> require(workspaceId, connection.id()))
                .orElseThrow(() -> new EntityNotFoundException("Outline connection", Long.toString(workspaceId)));
    }

    public Optional<Access> findActive(long workspaceId, long connectionId) {
        return connections
                .findActive(new WorkspaceConnectionRef(IntegrationKind.OUTLINE, workspaceId, null, connectionId))
                .filter(this::admits)
                .map(OutlineConnectionResolver::grantOf);
    }

    public Optional<Access> find(WorkspaceConnectionRef ref) {
        if (!IntegrationKind.OUTLINE.equals(ref.kind())) return Optional.empty();
        return findActive(ref.workspaceId(), ref.connectionId())
                .filter(grant -> ref.providerAccountId() == null
                        || ref.providerAccountId().equals(grant.teamId()));
    }

    private static Access grantOf(StoredConnection connection) {
        var config = (OutlineConfig) connection.config();
        var fence = connection.fencingToken();
        String team = Objects.requireNonNull(config.teamId());
        var source = new Connection(
                connection.workspaceId(), connection.id(), fence.kind().path(), team);
        return new Access(
                new Grant(source, fence.lifecycleGeneration(), fence.credentialGeneration()),
                team,
                Objects.requireNonNull(config.serverUrl()));
    }

    @Override
    public Optional<BearerToken> keyOf(Access grant) {
        return credentials.requireToken(
                grant.grant(), IntegrationKind.OUTLINE, ConnectionPurpose.WORK, row -> grant.equals(grantOf(row)));
    }

    public boolean isUsable(Access grant) {
        try {
            return keyOf(grant).isPresent();
        } catch (ConnectionEndedException ended) {
            return false;
        }
    }

    public boolean isCurrent(Access grant) {
        return credentials.isCurrent(
                grant.workspaceId(), ConnectionFencingToken.from(grant.grant()), ConnectionPurpose.WORK);
    }

    @Override
    public void requireCurrent(Access grant) {
        credentials.requireCurrent(
                grant.workspaceId(), ConnectionFencingToken.from(grant.grant()), ConnectionPurpose.WORK);
    }

    @Override
    public void observeKey(Access grant, Instant askedAt, boolean refused) {
        try {
            recorder.observeCredential(
                    grant.workspaceId(), ConnectionFencingToken.from(grant.grant()), askedAt, refused);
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
    public Optional<Access> forDelivery(String subscriptionId, @Nullable String route) {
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
    public Optional<Connection> forDeletion(String subscriptionId, @Nullable String route) {
        if (subscriptionId.isBlank() || route == null) return Optional.empty();
        return connections
                .findActive(IntegrationKind.OUTLINE, WebhookSet.Target.SUBSCRIPTION, subscriptionId, route)
                .filter(connection -> connection.config() instanceof OutlineConfig config && isNamed(config.teamId()))
                .map(connection -> new Connection(
                        connection.workspaceId(),
                        connection.id(),
                        IntegrationKind.OUTLINE.path(),
                        ((OutlineConfig) connection.config()).teamId()));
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
