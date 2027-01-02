package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import io.micrometer.core.instrument.Tags;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Counts the connections that wait for an admin, such as one whose token the provider refuses. It reads the stored
 * state, so a restart keeps the count and a replaced token ends it. The labels name no workspace and no connection.
 */
@Component
@ConditionalOnServerRole
public final class ConnectionProblemGauge {

    private final ConnectionRepository connections;
    private final ConnectionsOfOrganization organization;
    private final Workspaces workspaces;
    private final IntegrationCatalog tools;

    /** One problem of one connection. A connection with two problems counts once for each. */
    private record WaitingConnection(long workspaceId, IntegrationKind kind, ConnectionProblemType problem) {}

    public ConnectionProblemGauge(
            ConnectionRepository connections,
            ConnectionsOfOrganization organization,
            Workspaces workspaces,
            IntegrationCatalog tools,
            StoredGauges gauges) {
        this.connections = connections;
        this.organization = organization;
        this.workspaces = workspaces;
        this.tools = tools;
        var read = gauges.rows(ConnectionMetricNames.CONNECTION_PROBLEMS, this::waiting);
        for (IntegrationKind kind : tools.readableKinds()) {
            for (ConnectionProblemType problem : ConnectionProblemType.values()) {
                read.gauge(
                        ConnectionMetricNames.CONNECTION_PROBLEMS,
                        "Active connections with a problem that an admin must solve",
                        Tags.of(
                                "kind", kind.name().toLowerCase(Locale.ROOT),
                                "problem", problem.name().toLowerCase(Locale.ROOT)),
                        waiting -> waiting.stream()
                                .filter(connection -> connection.kind().equals(kind) && connection.problem() == problem)
                                .count());
            }
        }
    }

    /** A suspended workspace does not sync, and a disconnected connection needs nothing, so neither counts. */
    private List<WaitingConnection> waiting() {
        var found =
                organization.collect(workspace -> connections.findActiveRows(workspace, tools.readableKinds())).stream()
                        .flatMap(connection -> connection.problems().stream()
                                .map(problem -> new WaitingConnection(
                                        connection.workspaceId(), connection.kind(), problem.type())))
                        .toList();
        if (found.isEmpty()) return found;
        var active = workspaces.active().stream().map(WorkspaceFacts::id).collect(Collectors.toSet());
        return found.stream()
                .filter(connection -> active.contains(connection.workspaceId()))
                .toList();
    }
}
