package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.api.DeliveryRoute;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.inbox.EventSubject;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventSubscriptions;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope.Admitted;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * A workspace receives the deliveries that the {@link DeliveryRoute} of its connection matches. A workspace outside the
 * instance's scope filter receives none, and a paused one receives only a notice that ends one of its connections.
 */
@Component
public class WorkspaceEventSubscriptions implements ProviderEventSubscriptions {

    private final WorkspaceEventScope workspaces;
    private final ConnectionQueries connections;
    private final Map<IntegrationKind, DeliveryRoute> routes;

    public WorkspaceEventSubscriptions(
            WorkspaceEventScope workspaces, ConnectionQueries connections, List<DeliveryRoute> routes) {
        this.workspaces = workspaces;
        this.connections = connections;
        this.routes = routes.stream().collect(Collectors.toUnmodifiableMap(DeliveryRoute::kind, Function.identity()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Subscription> subscribers(String subject, Map<String, String> headers) {
        return EventSubject.kindFromSubjectPrefix(subject)
                .flatMap(kind -> Optional.ofNullable(routes.get(kind)))
                .map(route -> subscribers(route, subject, headers))
                .orElse(List.of());
    }

    private List<Subscription> subscribers(DeliveryRoute route, String subject, Map<String, String> headers) {
        var holders = route.holders(subject, headers);
        if (holders.isPresent()) {
            return holders.get().stream()
                    .filter(holder ->
                            admitted(route, holder.workspaceId(), subject).isPresent())
                    .sorted(Comparator.comparingLong(Subscription::workspaceId)
                            .thenComparingLong(Subscription::connectionId))
                    .toList();
        }
        return route.workspaces(subject).orElseGet(() -> connected(route.kind())).stream()
                .distinct()
                .sorted()
                .flatMap(workspaceId -> admitted(route, workspaceId, subject).stream()
                        .flatMap(workspace -> connections.findByWorkspaceId(workspaceId).stream()
                                .filter(connection -> connection.kind() == route.kind())
                                .filter(connection -> route.filters(connection, workspace).stream()
                                        .anyMatch(filter -> EventSubject.matchesFilter(filter, subject)))
                                .sorted(Comparator.comparingLong(ConnectionView::id))
                                .map(connection -> new Subscription(workspaceId, connection.id()))))
                .toList();
    }

    private Optional<Admitted> admitted(DeliveryRoute route, long workspaceId, String subject) {
        String removal = route.removalNotice();
        return removal != null && subject.matches(removal)
                ? workspaces.admittedForRemoval(workspaceId)
                : workspaces.admitted(workspaceId);
    }

    /** Route membership and lifecycle admission are separate: the receiver locks and checks the latter. */
    private List<Long> connected(IntegrationKind kind) {
        return Arrays.stream(IntegrationState.values())
                .flatMap(state -> connections.findWorkspaceIdsByKindAndState(kind, state).stream())
                .toList();
    }
}
