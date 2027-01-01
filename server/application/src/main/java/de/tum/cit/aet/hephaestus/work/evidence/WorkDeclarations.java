package de.tum.cit.aet.hephaestus.work.evidence;

import de.tum.cit.aet.hephaestus.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Use a connection's own reader and destinations together. Neither grants permission to read an item. */
@Component
@RequiredArgsConstructor
public class WorkDeclarations {
    private final List<Integration<?, ?, ?, ?>> integrations;
    private final IntegrationManifestRegistry manifests;
    private final ItemDescriptorRegistry descriptors;
    private final ItemReaders connections;
    private final WorkItems items;

    public record Declaration(String provider, ItemKind kind, ItemParts.Kind read, Set<CopyCapability> destinations) {
        public Declaration {
            destinations = Set.copyOf(destinations);
        }

        public boolean permits(Collection<String> parts, CopyCapability destination) {
            return !parts.isEmpty() && read.parts().keySet().containsAll(parts) && destinations.contains(destination);
        }
    }

    public List<Declaration> connected(long workspaceId) {
        return declared(connections.active(workspaceId).values());
    }

    public List<Declaration> registered() {
        return declared(integrations.stream().map(Integration::provider).toList());
    }

    private List<Declaration> declared(Collection<String> providers) {
        var result = new HashMap<ItemKind, Declaration>();
        for (var tool : manifests.registeredKinds()) {
            if (!providers.contains(tool.path())) continue;
            var readers = integrations.stream()
                    .filter(integration -> integration.provider().equals(tool.path()))
                    .toList();
            if (readers.size() != 1) continue;
            var parts = readers.getFirst().read().parts().kinds();
            var review = manifests.manifestFor(tool).orElseThrow().reviewContribution();
            for (var kind : review.observes()) {
                var descriptor = descriptors.descriptorFor(kind).filter(ItemDescriptor::reviewable);
                var read = parts.get(kind.value());
                if (descriptor.isEmpty() || read == null || !kind.common().equals(read.common())) continue;
                var destinations = review.delivers().getOrDefault(kind, Set.of()).stream()
                        .filter(descriptor.get().copyCapabilities()::contains)
                        .collect(Collectors.toSet());
                if (result.putIfAbsent(kind, new Declaration(tool.path(), kind, read, destinations)) != null)
                    throw new IllegalStateException("Two integrations claim the same kind of work");
            }
        }
        return List.copyOf(result.values());
    }

    /** Recheck the selected connection at delivery. Another live connection to the same provider cannot replace it. */
    public Map<Long, Declaration> selected(long workspaceId, Set<Long> itemIds) {
        if (itemIds.isEmpty()) return Map.of();
        var active = connections.active(workspaceId);
        var declarations = declared(active.values());
        var result = new HashMap<Long, Declaration>();
        var ambiguous = new HashSet<Long>();
        for (var row : items.items(workspaceId, itemIds)) {
            if (!itemIds.contains(row.id()) || row.removedAt() != null || row.connectionId() == null) continue;
            for (var declaration : declarations) {
                if (declaration.kind().value().equals(row.kind())
                        && declaration.provider().equals(active.get(row.connectionId()))
                        && result.putIfAbsent(row.id(), declaration) != null) ambiguous.add(row.id());
            }
        }
        ambiguous.forEach(result::remove);
        return Map.copyOf(result);
    }
}
