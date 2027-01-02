package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connection;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineLimits;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.webhook.OutlineDeliveryProof;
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
        return connections.active(workspaceId, IntegrationKind.OUTLINE).stream()
                .filter(row -> row.config() instanceof OutlineConfig)
                .map(row -> server(row, false))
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
    public List<Server> at(Set<Long> serverIds) {
        return connections.findAt(IntegrationKind.OUTLINE, serverIds).stream()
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
                        : limits.flatMap(reader -> reader.latestLimit(url)).orElse(null),
                row.serverId());
    }

    @Override
    public Optional<Access> access(long workspaceId, long connectionId) {
        return resolver.flatMap(reader -> reader.findActive(workspaceId, connectionId));
    }

    @Override
    public boolean accepts(Access access, Check check) {
        return resolver.filter(reader -> check == Check.CURRENT ? reader.isCurrent(access) : reader.isUsable(access))
                .isPresent();
    }

    @Override
    public Delivery delivery(Event.Connection proof) {
        var delivery = OutlineDeliveryProof.resolve(proof);
        if (delivery instanceof Access access) resolver.orElseThrow().requireCurrent(access, ConnectionPurpose.WORK);
        return delivery;
    }
}
