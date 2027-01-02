package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Authorized;
import java.util.Collection;
import java.util.Map;

/**
 * An {@link WorkPins} whose model labels depend on author consent or the reader's access.
 */
public interface ModelItemLabels {
    /** The labels a model may read: without the words that the source's capture of the item would leave out. */
    Map<Long, ItemLabel> modelLabels(long workspaceId, Collection<ItemRef> items);

    /** A personal reader can have access to additional items on this connection. */
    default Map<Long, ItemLabel> modelLabels(Authorized reader, Collection<ItemRef> items) {
        return modelLabels(reader.workspaceId(), items);
    }
}
