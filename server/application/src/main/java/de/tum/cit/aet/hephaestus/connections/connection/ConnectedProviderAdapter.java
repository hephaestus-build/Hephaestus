package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.WorkspaceConfigRow;
import de.tum.cit.aet.hephaestus.workspaces.spi.ConnectedProvider;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ConnectedProviderAdapter implements ConnectedProvider {
    private final ActiveConnections sources;
    private final IdentityProviderLookup identityProviders;
    private final ConnectionRepository connections;
    private final IntegrationCatalog tools;

    @Override
    public Optional<Provider> find(long workspaceId) {
        return sources.findActive(workspaceId).map(source -> new Provider(source.kind(), source.serverUrl()));
    }

    @Override
    public Map<Long, Listing> findAll(Collection<Long> workspaceIds) {
        if (workspaceIds.isEmpty()) return Map.of();
        var active = connections.findActiveWorkspaceConfigs(workspaceIds, tools.readableKinds()).stream()
                .collect(Collectors.groupingBy(WorkspaceConfigRow::workspaceId));
        var listings = new HashMap<Long, Listing>();
        for (Long id : workspaceIds) listings.put(id, listing(active.getOrDefault(id, List.of())));
        return listings;
    }

    private static Listing listing(List<WorkspaceConfigRow> active) {
        IntegrationKind kind = SourceConnectionReader.onlyActive(active.stream()
                        .filter(row -> SourceConnectionReader.SOURCE_KINDS.contains(row.kind()))
                        .toList())
                .filter(row ->
                        SourceConnectionReader.access(row.kind(), row.config()).isPresent())
                .map(WorkspaceConfigRow::kind)
                .orElse(null);
        return new Listing(
                kind,
                active.stream()
                        .flatMap(row -> row.config().linkHosts().stream())
                        .collect(Collectors.toUnmodifiableSet()));
    }

    @Override
    public Optional<Long> findIdentityProviderId(long workspaceId) {
        return sources.findActive(workspaceId)
                .flatMap(source -> identityProviders.findId(source.kind().scmProviderType(), source.serverUrl()));
    }

    @Override
    public Optional<Instant> findConnectedAt(long workspaceId) {
        return sources.findActive(workspaceId)
                .flatMap(source -> connections.findCreatedAt(source.connectionId(), workspaceId));
    }

    /** Two active source connections are no error here: a join by link then stays refused. */
    @Override
    public boolean syncsMembers(long workspaceId) {
        return connections.findViewsByWorkspaceId(workspaceId).stream()
                .anyMatch(connection -> connection.kind().family() == IntegrationFamily.SCM
                        && connection.state() == ConnectionState.ACTIVE);
    }

    @Override
    public Map<IntegrationKind, SourceState> sourceStates(long workspaceId) {
        var result = new EnumMap<IntegrationKind, SourceState>(IntegrationKind.class);
        for (var row : connections.findSummaryRows(workspaceId, tools.readableKinds())) {
            if (row.state() == ConnectionState.DISCONNECTED) {
                result.putIfAbsent(row.kind(), SourceState.DISCONNECTED);
            } else {
                boolean stopped = row.problems().stream()
                        .anyMatch(problem -> problem.type().stopsSync());
                result.put(row.kind(), stopped ? SourceState.STOPPED : SourceState.ACTIVE);
            }
        }
        return result;
    }

    @Override
    public List<LinkableConnection> findLinkable(long workspaceId) {
        return connections.findSettingsRows(workspaceId, tools.readableKinds()).stream()
                .flatMap(connection -> connection.config().accountLink().stream()
                        .map(link -> new LinkableConnection(
                                connection.id(),
                                connection.kind(),
                                connection.state() == ConnectionState.ACTIVE,
                                link.serverUrl(),
                                link.teamId(),
                                link.teamName(),
                                connection.displayName())))
                .toList();
    }
}
