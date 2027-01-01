package de.tum.cit.aet.hephaestus.context.entities.items.registry;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Authorized;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ModelItemLabels;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkPins;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

@Component
@NamedInterface(name = "registry", propagate = false)
public class RegisteredItemLabels {
    private final StoredWorkReads sources;

    public RegisteredItemLabels(StoredWorkReads sources) {
        this.sources = sources;
    }

    /** Labels for a person who reads the product. */
    public Map<Long, ItemLabel> labels(long workspaceId, Collection<ItemRef> items) {
        return read(workspaceId, items, WorkPins::labels);
    }

    /** Labels a model may read; see {@link ModelItemLabels}. */
    public Map<Long, ItemLabel> modelLabels(long workspaceId, Collection<ItemRef> items) {
        return read(
                workspaceId,
                items,
                (source, workspace, refs) -> source instanceof ModelItemLabels readable
                        ? readable.modelLabels(workspace, refs)
                        : source.labels(workspace, refs));
    }

    public Map<Long, ItemLabel> modelLabels(Authorized reader, Collection<ItemRef> items) {
        for (var item : items) {
            if (item.connectionId() == null || item.connectionId() != reader.connectionId())
                throw new SecurityException();
        }
        return read(
                reader.workspaceId(),
                items,
                (source, workspace, refs) -> source instanceof ModelItemLabels readable
                        ? readable.modelLabels(reader, refs)
                        : source.labels(workspace, refs));
    }

    private Map<Long, ItemLabel> read(long workspaceId, Collection<ItemRef> items, Reader reader) {
        Map<Long, ItemLabel> labels = new HashMap<>();
        for (ItemRef item : items)
            if (item.workspaceId() != workspaceId)
                throw new IllegalArgumentException("Item belongs to another workspace");
        Map<WorkPins, List<ItemRef>> grouped = new HashMap<>();
        // Retained history outlives enabled adapters; absent labels use the product's descriptor fallback.
        items.stream()
                .distinct()
                .forEach(item -> sources.pins(item)
                        .ifPresent(source -> grouped.computeIfAbsent(source, ignored -> new ArrayList<>())
                                .add(item)));
        grouped.forEach((source, refs) -> {
            Map<Long, ItemLabel> batch = reader.labels(source, workspaceId, refs);
            var requested = refs.stream().map(ItemRef::itemId).collect(Collectors.toSet());
            if (!requested.containsAll(batch.keySet()))
                throw new IllegalStateException("Source returned an unrequested item label");
            batch.forEach((id, label) -> {
                if (id.longValue() != label.itemId()) throw new IllegalStateException("Label has a different item id");
            });
            labels.putAll(batch);
        });
        return Map.copyOf(labels);
    }

    private interface Reader {
        Map<Long, ItemLabel> labels(WorkPins source, long workspaceId, Collection<ItemRef> items);
    }
}
