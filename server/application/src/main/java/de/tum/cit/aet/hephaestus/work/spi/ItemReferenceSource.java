package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/** A batch of workspace items for one reader. Omit an item unless the stored facts prove access. */
public interface ItemReferenceSource {
    static Map<Long, Long> bySource(long workspaceId, Collection<ItemRef> items, ItemKind kind) {
        var ids = new HashMap<Long, Long>();
        for (var item : items) {
            var id = item.sourceId();
            if (item.workspaceId() == workspaceId && item.kind().equals(kind) && id != null) ids.put(id, item.itemId());
        }
        return ids;
    }

    Map<Long, ProviderReference> references(long workspaceId, long accountId, Collection<ItemRef> items);
}
