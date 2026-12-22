package de.tum.cit.aet.hephaestus.connections.outline;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.api.DeliveryRoute;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.inbox.ConsumerSubjectMath;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope.Admitted;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** A connection receives the events of its Outline subscription. */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
public class OutlineDeliveryRoute implements DeliveryRoute {

    /** The key and route IDs of the endpoint that verified the delivery, stored together as keyId/routeId. */
    public static final String ROUTE = "Hephaestus-Route";

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public Set<String> filters(ConnectionView connection, Admitted workspace) {
        return connection.config() instanceof ConnectionConfig.OutlineConfig outline
                        && outline.webhookSubscriptionId() != null
                        && !outline.webhookSubscriptionId().isBlank()
                ? Set.of(ConsumerSubjectMath.subscriptionFilter("outline", outline.webhookSubscriptionId()))
                : Set.of();
    }

    @Override
    public boolean matches(ConnectionConfig config, long workspaceId, Map<String, String> headers) {
        return config instanceof ConnectionConfig.OutlineConfig outline
                && outline.webhookRoute() != null
                && outline.webhookRoute().equals(headers.get(ROUTE));
    }
}
