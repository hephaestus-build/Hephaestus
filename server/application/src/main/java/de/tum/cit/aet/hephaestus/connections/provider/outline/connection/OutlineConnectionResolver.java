package de.tum.cit.aet.hephaestus.connections.provider.outline.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.OutlineKeys;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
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
public class OutlineConnectionResolver implements OutlineAccess, OutlineKeys {
    private static final Logger log = LoggerFactory.getLogger(OutlineConnectionResolver.class);

    private final StoredConnectionQuery connections;
    private final CredentialReader credentials;
    private final OutlineOriginPolicy originPolicy;
    private final WorkspaceSummaryQuery workspaceStates;
    private final ConnectionProblemRecorder recorder;

    @Override
    public Optional<Grant> findActive(long workspaceId) {
        return active(workspaceId).map(OutlineConnectionResolver::grantOf);
    }

    @Override
    public Optional<Grant> find(WorkspaceConnectionRef ref) {
        if (ref.kind() != IntegrationKind.OUTLINE) return Optional.empty();
        return active(ref.workspaceId())
                .filter(connection -> connection.id() == ref.connectionId())
                .map(OutlineConnectionResolver::grantOf)
                .filter(grant -> ref.providerAccountId() == null
                        || ref.providerAccountId().equals(grant.teamId()));
    }

    private static Grant grantOf(StoredConnection connection) {
        var config = (OutlineConfig) connection.config();
        return new Grant(
                connection.workspaceId(),
                Objects.requireNonNull(config.teamId()),
                Objects.requireNonNull(config.serverUrl()),
                connection.fencingToken());
    }

    @Override
    public Optional<BearerToken> keyOf(Grant grant) {
        return active(grant.workspaceId())
                .filter(connection -> grant.equals(grantOf(connection)))
                .flatMap(credentials::findBearerToken);
    }

    @Override
    public boolean isUsable(Grant grant) {
        return keyOf(grant).isPresent();
    }

    @Override
    public Optional<Grant> current(Grant grant) {
        return find(grant.ref()).filter(grant::equals);
    }

    @Override
    public void observeKey(Grant grant, Instant askedAt, boolean refused) {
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
    @Override
    public Optional<Grant> forDelivery(String subscriptionId, @Nullable String route) {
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

    private Optional<StoredConnection> active(long workspaceId) {
        return connections.findActive(workspaceId, IntegrationKind.OUTLINE).filter(this::admits);
    }

    private boolean admits(StoredConnection connection) {
        return connection.config() instanceof OutlineConfig config
                && isNamed(config.teamId())
                && isNamed(config.serverUrl())
                && workspaceStates
                        .findState(connection.workspaceId())
                        .filter(WorkspaceState::active)
                        .isPresent();
    }

    private static boolean isNamed(@Nullable String value) {
        return value != null && !value.isBlank();
    }
}
