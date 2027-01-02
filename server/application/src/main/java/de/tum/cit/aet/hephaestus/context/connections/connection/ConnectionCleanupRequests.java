package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceCleanups;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperations;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.RequestingConnection;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * Requests the removal of what a connection leaves at its provider, in the transaction of the caller. What another
 * active connection still holds stays. The caller holds the identity locks, except for {@link #request(Connection)},
 * which takes them.
 */
@Service
@RequiredArgsConstructor
class ConnectionCleanupRequests {
    private final ConnectionRepository connections;
    private final ConnectionsOfOrganization organization;
    private final ConnectionResources resources;
    private final ProviderResourceOperations operations;
    private final ProviderResourceCleanups cleanups;
    private final EndingTokens endingTokens;

    static RequestingConnection requesting(Connection connection) {
        return new RequestingConnection(
                connection.getWorkspaceId(),
                Objects.requireNonNull(connection.getId()),
                connection.getLifecycleGeneration(),
                connection.getCredentialsGeneration(),
                Objects.requireNonNull(connection.getVersion()));
    }

    void request(Connection connection) {
        List<ProviderResource> targets = resources.held(connection);
        operations.coordinate(targets);
        boolean earlierCallUntracked = !connection.providerOperationWasCaptured()
                && connection.getState() == ConnectionState.DISCONNECTED
                && connection.getProviderResourceCleanupRequestedAt() != null;
        for (ProviderResource target : targets) {
            if (heldByLiveConnection(connection.getId(), target)) continue;
            if (target.type() == ResourceType.BOT_TOKEN && staysAtProvider(connection)) continue;
            if (earlierCallUntracked) cleanups.requestUntracked(requesting(connection), target);
            else cleanups.request(requesting(connection), target);
        }
    }

    /** Only a person makes a token that Hephaestus renews, and not each of them may end with the connection. */
    private boolean staysAtProvider(Connection connection) {
        ConnectionConfig config = connection.getConfig();
        return config.renewsToken()
                && !endingTokens.endsWith(
                        connection.getWorkspaceId(), connection.getId(), connection.getKind(), config);
    }

    void requestDisplaced(Connection owner, WebhookSet held, WebhookSet next) {
        Set<String> kept = resources.hookResources(owner.getKind(), owner.getConfig(), next).stream()
                .map(ProviderResource::identity)
                .collect(Collectors.toSet());
        resources.hookResources(owner.getKind(), owner.getConfig(), held).stream()
                .filter(resource -> !kept.contains(resource.identity()))
                .forEach(displaced -> request(owner, displaced));
    }

    /**
     * Skips a resource that an active connection holds, {@code owner} included. There is no {@code owner} when its
     * workspace was removed.
     */
    void request(@Nullable Connection owner, ProviderResource resource) {
        if (heldByLiveConnection(null, resource)) return;
        cleanups.request(owner == null ? null : requesting(owner), resource);
    }

    private boolean heldByLiveConnection(@Nullable Long removingId, ProviderResource target) {
        if (target.type().hookTarget().isPresent()) {
            return resources.anyHookOwner(
                    target,
                    owner -> owner.state() == ConnectionState.ACTIVE
                            && !Objects.equals(owner.connectionId(), removingId));
        }
        var kind = target.kind();
        return organization.any(
                kind,
                workspace -> connections.findActiveWorkspaceConfigs(workspace, Set.of(kind)).stream()
                        .filter(owner -> !Objects.equals(owner.connectionId(), removingId))
                        .flatMap(owner -> resources.namedBy(kind, owner.config(), null).stream())
                        .anyMatch(owned -> resources.overlaps(owned, target)));
    }
}
