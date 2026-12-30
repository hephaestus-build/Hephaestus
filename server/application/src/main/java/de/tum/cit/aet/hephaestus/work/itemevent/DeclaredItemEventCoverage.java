package de.tum.cit.aet.hephaestus.work.itemevent;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventCoverage;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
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
            covered.addAll(contributionOf(kind).raises().keySet());
        }
        return Set.copyOf(covered);
    }

    @Override
    public Set<ItemEventName> connectedCoverage(long workspaceId) {
        Set<ItemEventName> covered = new HashSet<>();
        for (IntegrationKind kind : manifests.registeredKinds()) {
            if (connections.findActiveId(workspaceId, kind).isPresent()) {
                covered.addAll(contributionOf(kind).raises().keySet());
            }
        }
        return Set.copyOf(covered);
    }

    @Override
    public Set<IntegrationKind> raisedBy(ItemEventName event) {
        return manifests.registeredKinds().stream()
                .filter(kind -> contributionOf(kind).raises().containsKey(event))
                .collect(Collectors.toUnmodifiableSet());
    }

    private IntegrationManifest.ReviewContribution contributionOf(IntegrationKind kind) {
        return manifests
                .manifestFor(kind)
                .map(IntegrationManifest::reviewContribution)
                .orElseGet(IntegrationManifest.ReviewContribution::none);
    }
}
