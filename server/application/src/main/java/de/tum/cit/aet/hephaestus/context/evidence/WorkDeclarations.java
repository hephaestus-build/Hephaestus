package de.tum.cit.aet.hephaestus.context.evidence;

import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.entities.items.ReviewPart;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Use a connection's own reader and destinations together. Neither grants permission to read an item. */
@Component
@RequiredArgsConstructor
public class WorkDeclarations {
    // Read on use: an integration can need an owner that reads these declarations.
    private final ObjectProvider<Integration<?, ?, ?, ?>> integrations;
    private final IntegrationManifestRegistry manifests;
    private final ItemDescriptorRegistry descriptors;
    private final ItemReaders connections;
    private final WorkItems items;

    public record Declaration(
            String provider,
            ItemKind kind,
            ItemParts.Kind read,
            Set<CopyCapability> destinations,
            Set<SourceKind> sources,
            Set<SourceKind> complete) {
        public Declaration {
            destinations = Set.copyOf(destinations);
            sources = Set.copyOf(sources);
            complete = Set.copyOf(complete);
        }

        public boolean permits(Collection<String> parts, CopyCapability destination) {
            return !parts.isEmpty() && read.parts().keySet().containsAll(parts) && destinations.contains(destination);
        }
    }

    public boolean commentsOn(ItemKind kind) {
        return integrations.stream()
                .filter(integration -> integration.read().parts().kinds().containsKey(kind.value()))
                .flatMap(integration -> integration.actions().stream())
                .anyMatch(action -> action.operation() == Integration.Operation.COMMENT);
    }

    public List<Declaration> connected(long workspaceId) {
        return declared(connections.active(workspaceId).values());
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
                for (var destination : descriptor.get().copyCapabilities())
                    if (destination == CopyCapability.CONVERSATION || destination == CopyCapability.PRACTICE_PAGE)
                        destinations.add(destination);
                var sources = descriptor.get().reviewParts().stream()
                        .filter(part -> part.followFrom()
                                .map(root -> read.parts().containsKey(root)
                                        && read.relations().containsKey(part.part()))
                                .orElseGet(() -> read.parts().containsKey(part.part())))
                        .map(ReviewPart::kind)
                        .collect(Collectors.toSet());
                var rest = descriptor.get().rest();
                var complete = sources.stream()
                        .filter(source -> !descriptors.requireSource(source).memberOnly())
                        .filter(source -> {
                            var extra = rest.get(source);
                            return extra == null
                                    || (descriptors
                                                    .requireSource(source)
                                                    .followFrom()
                                                    .isPresent()
                                            ? read.relations().containsKey(extra)
                                            : read.parts().containsKey(extra));
                        })
                        .collect(Collectors.toSet());
                if (result.putIfAbsent(kind, new Declaration(tool.path(), kind, read, destinations, sources, complete))
                        != null) throw new IllegalStateException("Two integrations claim the same kind of work");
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
        var seen = new HashSet<Long>();
        var ambiguous = new HashSet<Long>();
        for (var row : items.items(workspaceId, itemIds)) {
            if (!itemIds.contains(row.id()) || row.removedAt() != null || row.connectionId() == null) continue;
            if (!seen.add(row.id())) ambiguous.add(row.id());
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
