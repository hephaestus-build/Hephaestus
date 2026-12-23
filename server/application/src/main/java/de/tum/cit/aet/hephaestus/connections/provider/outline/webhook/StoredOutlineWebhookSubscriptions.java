package de.tum.cit.aet.hephaestus.connections.provider.outline.webhook;

import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookQueries;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess.Grant;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The webhook subscription that an Outline connection stores. Each registration is recorded first. */
@Component
@RequiredArgsConstructor
class StoredOutlineWebhookSubscriptions {
    private final ConnectionQueries connections;
    private final ConnectionWebhookQueries hooks;
    private final ProviderResourceRegistrations registrations;

    /** A subscription that Outline created for a registration. */
    record Created(UUID hook, String subscriptionId, String deliveryUrl, String route) {}

    /** What the connection stores, or empty when it is gone. */
    Optional<WebhookSet> find(Grant grant) {
        return connections
                .findReferenced(grant.ref())
                .filter(connection -> connection.config() instanceof OutlineConfig)
                .map(connection -> hooks.find(grant.workspaceId(), grant.connectionId()));
    }

    /**
     * Records a registration before Outline is asked for it, so that a subscription whose answer is lost is found and
     * removed. The caller must have no transaction that spans the request.
     *
     * @param read what the connection stored when the caller decided to register
     * @param hook the new subscription's own ID at Hephaestus. The subscription name carries it
     * @throws org.springframework.orm.ObjectOptimisticLockingFailureException when the connection, its key or its
     *     subscription changed since the caller read them
     */
    UUID begin(Grant grant, WebhookSet read, UUID hook, String deliveryUrl) {
        return registrations.beginRegistration(
                grant.workspaceId(),
                grant.connectionId(),
                grant.connection().lifecycleGeneration(),
                grant.connection().credentialGeneration(),
                read,
                resource(grant, ResourceType.REGISTRATION, hook.toString(), deliveryUrl));
    }

    /**
     * Stores the new subscription in place of the earlier one, whose removal the same step requests, and closes the
     * record.
     *
     * @return {@code false} when the connection or its key changed since {@link #begin}. The new subscription is then
     *     removed, and the earlier one stays.
     */
    boolean complete(Grant grant, UUID registration, Created created) {
        Resource subscription =
                resource(grant, ResourceType.SUBSCRIPTION, created.subscriptionId(), created.deliveryUrl());
        return registrations.completeRegistration(
                grant.workspaceId(),
                grant.connectionId(),
                registration,
                subscription,
                ignored -> WebhookSet.subscription(
                        UUID.randomUUID(),
                        new WebhookSet.Hook(
                                created.hook(), null, created.subscriptionId(), subscription.ownershipHash()),
                        created.route()));
    }

    /** Closes the record of a registration that created nothing at Outline. */
    void abandon(Grant grant, UUID registration) {
        registrations.cancelRegistration(grant.workspaceId(), grant.connectionId(), registration);
    }

    private static Resource resource(Grant grant, ResourceType type, String id, String deliveryUrl) {
        return new Resource(
                grant.ref().kind(), grant.serverUrl(), type, "", id, ProviderResourceAdapter.fingerprint(deliveryUrl));
    }
}
