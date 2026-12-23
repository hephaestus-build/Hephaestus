package de.tum.cit.aet.hephaestus.connections.provider.outline.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks;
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
    private final ConnectionWebhooks webhooks;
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
        // Each subscription has its own random route, so at most one connection has it.
        var usable = webhooks.holders(WebhookSet.Target.SUBSCRIPTION, subscriptionId).stream()
                .filter(holder -> route.equals(holder.route()))
                .flatMap(holder -> find(new WorkspaceConnectionRef(
                                IntegrationKind.OUTLINE, holder.workspaceId(), null, holder.connectionId()))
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

    private Optional<StoredConnection> active(long workspaceId) {
        return connections
                .findActive(workspaceId, IntegrationKind.OUTLINE)
                .filter(connection -> connection.config() instanceof OutlineConfig config
                        && isNamed(config.teamId())
                        && isNamed(config.serverUrl())
                        && workspaceStates
                                .findState(workspaceId)
                                .filter(WorkspaceState::active)
                                .isPresent());
    }

    private static boolean isNamed(@Nullable String value) {
        return value != null && !value.isBlank();
    }
}
