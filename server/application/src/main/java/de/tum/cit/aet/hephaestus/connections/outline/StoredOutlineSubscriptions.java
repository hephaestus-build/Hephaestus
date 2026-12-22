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
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class StoredOutlineSubscriptions implements OutlineSubscriptions {
    private final ConnectionQueries connections;
    private final ProviderResourceRegistrations registrations;

    @Override
    public Optional<Stored> find(Grant grant) {
        return connections
                .findReferenced(grant.ref())
                .flatMap(connection -> connection.config() instanceof OutlineConfig config
                        ? Optional.of(new Stored(config.webhookSubscriptionId(), config.webhookRoute()))
                        : Optional.empty());
    }

    @Override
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

    @Override
    public boolean complete(Grant grant, UUID registration, String subscriptionId, String route) {
        return close(grant, registration, stored -> {
            if (!(stored instanceof OutlineConfig config)) {
                throw new IllegalStateException("Expected OutlineConfig on workspace=" + grant.workspaceId());
            }
            return config.withWebhookSubscription(subscriptionId, route);
        });
    }

    @Override
    public void abandon(Grant grant, UUID registration) {
        close(grant, registration, UnaryOperator.identity());
    }

    private boolean close(Grant grant, UUID registration, UnaryOperator<ConnectionConfig> update) {
        return registrations.completeRegistration(grant.workspaceId(), grant.connectionId(), registration, update);
    }

    @Override
    public void retire(Grant grant) {
        registrations.retireCurrentHook(grant.workspaceId(), grant.connectionId());
    }
}
