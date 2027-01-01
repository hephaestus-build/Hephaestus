package de.tum.cit.aet.hephaestus.context.entities.events;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventCoverage;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

@Component
public class DeclaredItemEventCoverage implements ItemEventCoverage {

    private final IntegrationManifestRegistry manifests;
    private final ConnectionStatus connections;

    public DeclaredItemEventCoverage(IntegrationManifestRegistry manifests, ConnectionStatus connections) {
        this.manifests = manifests;
        this.connections = connections;
    }

    @Override
    public Set<ItemEventName> compiledCoverage() {
        Set<ItemEventName> covered = new HashSet<>();
        for (IntegrationKind kind : manifests.registeredKinds()) {
            covered.addAll(contributionOf(kind).raises());
        }
        return Set.copyOf(covered);
    }

    @Override
    public Set<ItemEventName> connectedCoverage(long workspaceId) {
        Set<ItemEventName> covered = new HashSet<>();
        for (IntegrationKind kind : manifests.registeredKinds()) {
            if (connections.hasActive(workspaceId, kind)) {
                covered.addAll(contributionOf(kind).raises());
            }
        }
        return Set.copyOf(covered);
    }

    @Override
    public Set<IntegrationKind> raisedBy(ItemEventName event) {
        return manifests.registeredKinds().stream()
                .filter(kind -> contributionOf(kind).raises().contains(event))
                .collect(Collectors.toUnmodifiableSet());
    }

    private IntegrationManifest.ReviewContribution contributionOf(IntegrationKind kind) {
        return manifests
                .manifestFor(kind)
                .map(IntegrationManifest::reviewContribution)
                .orElseGet(IntegrationManifest.ReviewContribution::none);
    }
}
