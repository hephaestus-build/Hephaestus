package de.tum.cit.aet.hephaestus.connections.provider.slack.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.inbox.DeliveryRoute;
import de.tum.cit.aet.hephaestus.connections.inbox.EventSubject;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope.Admitted;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** A connection receives the events of its Slack team. */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackDeliveryRoute implements DeliveryRoute {

    /** The verified author of the message that a delivery changes, when Slack's change does not name the author. */
    public static final String SOURCE_AUTHOR = "Hephaestus-Slack-Source-Author";

    /** The channel and {@code ts} of the message that a handled row holds, as {@code <channel>/<ts>}. */
    public static final String SOURCE = "Hephaestus-Slack-Source";

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    public String removalNotice() {
        return "^slack[.][^.]+[.]workspace[.](app_uninstalled|tokens_revoked)$";
    }

    @Override
    public Set<String> filters(ConnectionView connection, Admitted workspace) {
        return connection.config() instanceof SlackConfig slack
                        && slack.teamId() != null
                        && !slack.teamId().isBlank()
                ? Set.of(EventSubject.teamFilter("slack", slack.teamId()))
                : Set.of();
    }

    /** The signed payload names the team, and the subject carries it, so {@link #filters} has compared it already. */
    @Override
    public boolean matches(ConnectionConfig config, WorkspaceConnectionRef connection, Map<String, String> headers) {
        return true;
    }
}
