package de.tum.cit.aet.hephaestus.connections.provider.outline.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.contract.Connection;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Server;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.OutlineLimits;
import de.tum.cit.aet.hephaestus.connections.provider.outline.webhook.OutlineDeliveryProof;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class OutlineSourceReader implements Outline {
    private final StoredConnectionQuery connections;
    private final Optional<OutlineConnectionResolver> resolver;
    private final Optional<OutlineLimits> limits;

    @Override
    public List<Server> active(long workspaceId) {
        return connections
                .findActive(workspaceId, IntegrationKind.OUTLINE)
                .filter(row -> row.config() instanceof OutlineConfig)
                .map(row -> server(row, false))
                .stream()
                .toList();
    }

    @Override
    public Optional<Server> recorded(long workspaceId, long connectionId) {
        return connections.findAll(workspaceId, IntegrationKind.OUTLINE).stream()
                .filter(row -> row.id() == connectionId && row.config() instanceof OutlineConfig)
                .map(row -> server(row, true))
                .findFirst();
    }

    @Override
    public List<Server> at(Set<String> origins) {
        return connections.findAt(IntegrationKind.OUTLINE, origins).stream()
                .filter(row -> row.config() instanceof OutlineConfig)
                .map(row -> server(row, false))
                .toList();
    }

    private Server server(StoredConnection row, boolean includeLimit) {
        var config = row.config();
        var url = config.configuredUrl();
        return new Server(
                new Connection(row.workspaceId(), row.id(), IntegrationKind.OUTLINE.path(), config.providerAccountId()),
                row.active(),
                url,
                config.sourceOrigin(IntegrationKind.OUTLINE).orElse(null),
                !includeLimit || url == null
                        ? null
                        : limits.flatMap(reader -> reader.latest(url)).orElse(null));
    }

    @Override
    public Optional<Access> access(long workspaceId) {
        return resolver.flatMap(reader -> reader.findActive(workspaceId));
    }

    @Override
    public boolean accepts(Access access, Check check) {
        return resolver.filter(reader -> check == Check.CURRENT ? reader.isCurrent(access) : reader.isUsable(access))
                .isPresent();
    }

    @Override
    public Delivery delivery(Event.Connection proof) {
        var delivery = OutlineDeliveryProof.resolve(proof);
        if (delivery instanceof Access access) resolver.orElseThrow().requireCurrent(access);
        return delivery;
    }
}
