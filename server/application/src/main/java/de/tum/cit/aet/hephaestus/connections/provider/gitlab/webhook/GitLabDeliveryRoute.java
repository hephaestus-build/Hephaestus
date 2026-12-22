package de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.connections.inbox.DeliveryRoute;
import de.tum.cit.aet.hephaestus.connections.inbox.EventSubject;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope.Admitted;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** A connection receives every event of its own webhook. */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
public class GitLabDeliveryRoute implements DeliveryRoute {
    private final ConnectionWebhooks webhooks;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public Set<String> filters(ConnectionView connection, Admitted workspace) {
        return Set.of(EventSubject.connectionFilter("gitlab", connection.id()));
    }

    @Override
    public boolean matches(ConnectionConfig config, WorkspaceConnectionRef connection, Map<String, String> headers) {
        return config instanceof GitLabConfig gitlab
                && Long.toString(connection.workspaceId()).equals(headers.get(ProviderEvent.ROUTE_WORKSPACE))
                && ScmOrigin.of(gitlab.serverUrl())
                        .map(origin -> origin.equals(headers.get(ProviderEvent.ROUTE_ORIGIN)))
                        .orElse(false)
                && gitlab.gitlabGroupId().toString().equals(headers.get(ProviderEvent.ROUTE_GROUP_ID))
                && holdsHook(connection, headers);
    }

    /** A replaced webhook, or one that an earlier lifecycle registered, still signs its deliveries. */
    private boolean holdsHook(WorkspaceConnectionRef connection, Map<String, String> headers) {
        String registration = headers.get(ProviderEvent.ROUTE_REGISTRATION);
        String hook = headers.get(ProviderEvent.ROUTE_HOOK);
        String project = headers.get(ProviderEvent.ROUTE_PROJECT_ID);
        return registration != null
                && hook != null
                && webhooks.admits(
                        connection.workspaceId(),
                        connection.connectionId(),
                        UUID.fromString(registration),
                        UUID.fromString(hook),
                        project == null ? null : Long.valueOf(project));
    }
}
