package de.tum.cit.aet.hephaestus.integration.core.framework;

import de.tum.cit.aet.hephaestus.integration.core.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemSource;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

@Component
public class RegisteredItemLabels {
    private final ItemSourceRegistry sources;

    public RegisteredItemLabels(ItemSourceRegistry sources) {
        this.sources = sources;
    }

    /** Labels for a person who reads the product. */
    public Map<Long, ItemLabel> labels(long workspaceId, Collection<ItemRef> items) {
        return read(workspaceId, items, ItemSource::labels);
    }

    /** Labels a model may read; see {@link ItemSource#modelLabels}. */
    public Map<Long, ItemLabel> modelLabels(long workspaceId, Collection<ItemRef> items) {
        return read(workspaceId, items, ItemSource::modelLabels);
    }

    private Map<Long, ItemLabel> read(long workspaceId, Collection<ItemRef> items, Reader reader) {
        Map<Long, ItemLabel> labels = new HashMap<>();
        for (ItemRef item : items)
            if (item.workspaceId() != workspaceId)
                throw new IllegalArgumentException("Item belongs to another workspace");
        Map<ItemSource, List<ItemRef>> grouped = new HashMap<>();
        // Retained history outlives enabled adapters; absent labels use the product's descriptor fallback.
        items.stream()
                .distinct()
                .forEach(item -> sources.findSource(item)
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
        Map<Long, ItemLabel> labels(ItemSource source, long workspaceId, Collection<ItemRef> items);
    }
}
