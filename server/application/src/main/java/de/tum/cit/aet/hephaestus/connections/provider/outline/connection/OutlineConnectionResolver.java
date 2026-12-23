package de.tum.cit.aet.hephaestus.connections.provider.outline.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess;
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
    private final ConnectionWebhooks webhooks;
    private final ConnectionLocks locks;
    private final CredentialReader credentials;
    private final WorkspaceLocks workspaces;
    private final OutlineOriginPolicy originPolicy;
    private final WorkspaceSummaryQuery workspaceStates;
    private final ConnectionProblemRecorder recorder;

    @Override
    public Optional<Install> findActive(long workspaceId) {
        return active(workspaceId).map(row -> install(workspaceId, row));
    }

    @Override
    public Optional<Install> find(WorkspaceConnectionRef ref) {
        if (ref.kind() != IntegrationKind.OUTLINE) return Optional.empty();
        return active(ref.workspaceId())
                .filter(row -> row.getId() == ref.connectionId())
                .filter(row -> ref.providerAccountId() == null
                        || ref.providerAccountId().equals(row.getProviderAccountId()))
                .map(row -> install(ref.workspaceId(), row));
    }

    private Install install(long workspaceId, Connection row) {
        var config = (OutlineConfig) row.getConfig();
        return new Install(
                new Grant(
                        workspaceId,
                        Objects.requireNonNull(row.getProviderAccountId()),
                        Objects.requireNonNull(config.serverUrl()),
                        row.fencingToken()),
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
                && locks.hold(grant.workspaceId(), grant.connection()).isPresent()
                && current(grant).isPresent();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean tryHold(Grant grant) {
        // The lock compares the stored generations, and this transaction may hold an older copy of the row. The read
        // that follows still asks the database for the workspace.
        return connections
                        .tryHoldGrant(
                                grant.workspaceId(),
                                grant.connectionId(),
                                grant.connection().lifecycleGeneration(),
                                grant.connection().credentialGeneration())
                        .isPresent()
                && current(grant).isPresent();
    }

    @Override
    public void observeKey(Grant grant, String key, boolean refused) {
        try {
            recorder.observeCredential(IntegrationKind.OUTLINE, grant.workspaceId(), key, refused);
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
        // Each subscription has its own random route, so at most one connection has it.
        var usable = webhooks.holders(WebhookSet.Target.SUBSCRIPTION, subscriptionId).stream()
                .filter(holder -> route.equals(holder.route()))
                .flatMap(holder -> find(new WorkspaceConnectionRef(
                                IntegrationKind.OUTLINE, holder.workspaceId(), null, holder.connectionId()))
                        .map(Install::grant)
                        .filter(grant -> originPolicy.allows(grant.serverUrl()))
                        .stream())
                .findFirst();
        if (usable.isEmpty()) {
            log.debug(
                    "outline.consumer: no usable connection has the subscription and the route of a delivery, dropping");
            return Optional.empty();
        }
        var grant = usable.get();
        // A reconnect, also at another address, forgets the subscription as it changes the grant. So the
        // subscription is read after the grant: the new server must not receive work of the old one.
        WebhookSet stored = webhooks.find(grant.workspaceId(), grant.connectionId());
        boolean current = stored.single()
                .filter(subscription -> subscription.nativeId().equals(subscriptionId))
                .isPresent();
        if (!current || !route.equals(stored.route())) {
            log.warn("outline.consumer: delivery route does not match its subscription, dropping");
            return Optional.empty();
        }
        return Optional.of(grant);
    }

    private Optional<Connection> active(long workspaceId) {
        // A unique index lets a workspace hold one Outline connection that is not disconnected.
        return connections.findConnected(workspaceId, IntegrationKind.OUTLINE).stream()
                .findFirst()
                .filter(row -> row.getState() == ConnectionState.ACTIVE
                        && row.getProviderAccountId() != null
                        && !row.getProviderAccountId().isBlank()
                        && row.getConfig() instanceof OutlineConfig config
                        && config.serverUrl() != null
                        && !config.serverUrl().isBlank()
                        && workspaceStates
                                .findState(workspaceId)
                                .filter(WorkspaceState::active)
                                .isPresent());
    }
}
