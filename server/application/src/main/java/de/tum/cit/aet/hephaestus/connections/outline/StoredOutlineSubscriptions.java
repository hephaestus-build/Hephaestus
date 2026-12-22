package de.tum.cit.aet.hephaestus.connections.outline;

import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineAccess.Grant;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRegistrations;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The change-notification subscription that an Outline connection stores. Each registration is recorded first. */
@Component
@RequiredArgsConstructor
public class StoredOutlineSubscriptions {
    private final ConnectionQueries connections;
    private final ProviderResourceRegistrations registrations;

    /** What the connection stores, or empty when it is gone. */
    public Optional<Stored> find(Grant grant) {
        return connections
                .findReferenced(grant.ref())
                .flatMap(connection -> connection.config() instanceof OutlineConfig config
                        ? Optional.of(new Stored(config.webhookSubscriptionId(), config.webhookRoute()))
                        : Optional.empty());
    }

    /**
     * Records a registration before Outline is asked for it, so that a subscription whose answer is lost is found and
     * removed. The caller must have no transaction that spans the request.
     *
     * @param marker the part of the subscription name that only this registration uses
     */
    public UUID begin(Grant grant, String marker, String deliveryUrl) {
        return registrations.beginRegistration(
                grant.workspaceId(),
                grant.connectionId(),
                new Resource(
                        grant.ref().kind(),
                        grant.serverUrl(),
                        ResourceType.REGISTRATION,
                        "",
                        marker,
                        ProviderResourceAdapter.fingerprint(deliveryUrl)));
    }

    /**
     * Stores the new subscription and closes the record.
     *
     * @return {@code false} when the connection or its key changed since {@link #begin}. The subscription is then removed.
     */
    public boolean complete(Grant grant, UUID registration, String subscriptionId, String route) {
        return close(grant, registration, stored -> {
            if (!(stored instanceof OutlineConfig config)) {
                throw new IllegalStateException("Expected OutlineConfig on workspace=" + grant.workspaceId());
            }
            return config.withWebhookSubscription(subscriptionId, route);
        });
    }

    /** Closes the record of a registration that was never sent. */
    public void abandon(Grant grant, UUID registration) {
        close(grant, registration, UnaryOperator.identity());
    }

    private boolean close(Grant grant, UUID registration, UnaryOperator<ConnectionConfig> update) {
        return registrations.completeRegistration(grant.workspaceId(), grant.connectionId(), registration, update);
    }

    /** Requests the removal of the stored subscription at Outline. */
    public void retire(Grant grant) {
        registrations.retireCurrentHook(grant.workspaceId(), grant.connectionId());
    }

    public record Stored(@Nullable String subscriptionId, @Nullable String route) {}
}
