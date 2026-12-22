package de.tum.cit.aet.hephaestus.connections.scm.gitlab.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.consumer.ConsumerSubjectMath;
import de.tum.cit.aet.hephaestus.connections.handler.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.spi.DeliveryRoute;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope.Admitted;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** A connection receives every event of its own hook. */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
public class GitLabDeliveryRoute implements DeliveryRoute {

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public Set<String> filters(ConnectionView connection, Admitted workspace) {
        return Set.of(ConsumerSubjectMath.connectionFilter("gitlab", connection.id()));
    }

    @Override
    public boolean matches(ConnectionConfig config, long workspaceId, Map<String, String> headers) {
        return config instanceof ConnectionConfig.GitLabConfig gitlab
                && Long.toString(workspaceId).equals(headers.get(ProviderEvent.ROUTE_WORKSPACE))
                && ScmOrigin.of(gitlab.serverUrl())
                        .map(origin -> origin.equals(headers.get(ProviderEvent.ROUTE_ORIGIN)))
                        .orElse(false)
                && gitlab.gitlabGroupId().toString().equals(headers.get(ProviderEvent.ROUTE_GROUP_ID));
    }
}
