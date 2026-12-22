package de.tum.cit.aet.hephaestus.connections.outline;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrants;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
public class OutlineConnectionResolver implements OutlineAccess {
    private static final Logger log = LoggerFactory.getLogger(OutlineConnectionResolver.class);

    private final ConnectionRepository connections;
    private final OutlineConnectionRepository outlineConnections;
    private final ConnectionGrants grants;
    private final CredentialReader credentials;
    private final WorkspaceLocks workspaces;
    private final OutlineOriginPolicy originPolicy;
    private final WorkspaceSummaryQuery workspaceStates;

    @Override
    public Optional<Install> findActive(long workspaceId) {
        return active(workspaceId).map(row -> install(workspaceId, row));
    }

    @Override
    public Optional<Install> find(IntegrationRef ref) {
        if (ref.kind() != IntegrationKind.OUTLINE) return Optional.empty();
        return active(ref.workspaceId())
                .filter(row -> row.getId() == ref.connectionId())
                .filter(row -> ref.instanceKey() == null || ref.instanceKey().equals(row.getInstanceKey()))
                .map(row -> install(ref.workspaceId(), row));
    }

    private Install install(long workspaceId, Connection row) {
        var config = (ConnectionConfig.OutlineConfig) row.getConfig();
        return new Install(
                new Grant(
                        workspaceId,
                        Objects.requireNonNull(row.getInstanceKey()),
                        Objects.requireNonNull(config.serverUrl()),
                        row.grant()),
                () -> credentials
                        .credentialsOf(row)
                        .filter(BearerToken.class::isInstance)
                        .map(BearerToken.class::cast));
    }

    @Override
    public Optional<Install> current(Grant grant) {
        return find(grant.ref()).filter(install -> grant.equals(install.grant()));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hold(Grant grant) {
        // The workspace before the connection, as a purge locks them. The mirror starts a fresh transaction for each
        // attempt. Lock before the first binding read.
        return workspaces.holdActive(grant.workspaceId())
                && grants.hold(grant.workspaceId(), grant.connection()).isPresent()
                && current(grant).isPresent();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean tryHold(Grant grant) {
        // The lock compares the stored generations, and this transaction may hold an older copy of the row. The read
        // that follows still asks the database for the workspace and for another connection.
        return connections
                        .tryHoldGrant(
                                grant.workspaceId(),
                                grant.connectionId(),
                                grant.connection().lifecycleGeneration(),
                                grant.connection().credentialGeneration())
                        .isPresent()
                && current(grant).isPresent();
    }

    /**
     * The subscription ID comes from the body of the delivery, so it costs one indexed read and never a scan of all
     * connections.
     */
    @Override
    public Optional<Grant> forDelivery(String subscriptionId, @Nullable String route) {
        if (subscriptionId.isBlank()) return Optional.empty();
        var subscriptions = outlineConnections.findActiveBySubscriptionId(subscriptionId);
        if (subscriptions.size() > 1) {
            // Outline gives each subscription its own ID. A choice between two rows could refresh the wrong workspace.
            // Never log the ID: the sender supplies it.
            log.error(
                    "outline.consumer: {} ACTIVE connections have the subscription of a delivery, dropping",
                    subscriptions.size());
            return Optional.empty();
        }
        var subscription = subscriptions.isEmpty() ? null : subscriptions.getFirst();
        String registeredRoute = subscription == null ? null : subscription.getRoute();
        if (subscription == null || registeredRoute == null || registeredRoute.isBlank()) {
            log.debug("outline.consumer: no subscription for a delivery, dropping");
            return Optional.empty();
        }
        if (!registeredRoute.equals(route)) {
            log.warn("outline.consumer: delivery route does not match its subscription, dropping");
            return Optional.empty();
        }
        long workspaceId = subscription.getWorkspaceId();
        var grant = find(new IntegrationRef(IntegrationKind.OUTLINE, workspaceId, null, subscription.getConnectionId()))
                .map(Install::grant)
                // A reconnect at another address keeps the row. Its new server must not receive work of the old one.
                .filter(current -> current.serverUrl().equals(subscription.getServerUrl())
                        && originPolicy.allows(current.serverUrl()));
        if (grant.isEmpty()) {
            log.warn("outline.consumer: workspaceId={} has no usable connection for a delivery, dropping", workspaceId);
        }
        return grant;
    }

    private Optional<Connection> active(long workspaceId) {
        var rows = connections.findConnected(workspaceId, IntegrationKind.OUTLINE);
        if (rows.size() != 1) return Optional.empty();
        var row = rows.getFirst();
        if (row.getState() != IntegrationState.ACTIVE
                || row.getInstanceKey() == null
                || row.getInstanceKey().isBlank()
                || !(row.getConfig() instanceof ConnectionConfig.OutlineConfig config)
                || config.serverUrl() == null
                || config.serverUrl().isBlank()
                || workspaceStates
                        .findState(workspaceId)
                        .filter(WorkspaceState::active)
                        .isEmpty()) return Optional.empty();
        return Optional.of(row);
    }
}
