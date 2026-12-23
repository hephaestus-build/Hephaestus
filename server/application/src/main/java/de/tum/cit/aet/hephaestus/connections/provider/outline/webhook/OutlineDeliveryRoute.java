package de.tum.cit.aet.hephaestus.connections.provider.outline.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.connections.inbox.DeliveryRoute;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventSubscriptions.Subscription;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** A connection receives the events of its Outline subscription. */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OutlineDeliveryRoute implements DeliveryRoute {

    /** The key and route IDs of the endpoint that verified the delivery, stored together as keyId/routeId. */
    public static final String ROUTE = "Hephaestus-Route";

    private final ConnectionWebhooks webhooks;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    /** {@code <stream>.<subscriptionId>.<event>}, for the connection whose subscription posts to the verified route. */
    @Override
    public Optional<List<Subscription>> holders(String subject, Map<String, String> headers) {
        String[] tokens = subject.split("\\.", -1);
        String route = headers.get(ROUTE);
        if (tokens.length != 3 || route == null) return Optional.of(List.of());
        return Optional.of(webhooks.holders(WebhookSet.Target.SUBSCRIPTION, tokens[1]).stream()
                .filter(holder -> route.equals(holder.route()))
                .map(holder -> new Subscription(holder.workspaceId(), holder.connectionId()))
                .toList());
    }

    /**
     * Each subscription has its own random route. Selection compared it before the lock, and this reads it again. Under
     * the lock another route is final: the adoption of a replacement retired the subscription that sent this, so Outline
     * need not send it again.
     */
    @Override
    public boolean matches(ConnectionConfig config, WorkspaceConnectionRef connection, Map<String, String> headers) {
        String route = webhooks.find(connection.workspaceId(), connection.connectionId())
                .route();
        return config instanceof OutlineConfig && route != null && route.equals(headers.get(ROUTE));
    }
}
