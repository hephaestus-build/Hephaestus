package de.tum.cit.aet.hephaestus.connections.slack;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.consumer.ConsumerSubjectMath;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.spi.DeliveryRoute;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope.Admitted;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** A connection receives the events of its Slack team. */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackDeliveryRoute implements DeliveryRoute {

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    public Set<String> filters(ConnectionView connection, Admitted workspace) {
        return connection.config() instanceof ConnectionConfig.SlackConfig slack
                        && slack.teamId() != null
                        && !slack.teamId().isBlank()
                ? Set.of(ConsumerSubjectMath.teamFilter("slack", slack.teamId()))
                : Set.of();
    }

    /** The signed payload names the team, and the subject carries it, so {@link #filters} has compared it already. */
    @Override
    public boolean matches(ConnectionConfig config, long workspaceId, Map<String, String> headers) {
        return true;
    }
}
