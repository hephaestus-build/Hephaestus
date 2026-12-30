package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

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

    /** Extra facts must have the same audience as the reference. Never infer a revision from a time. */
    record Preview(
            ProviderReference reference,
            @Nullable Instant lastActivityAt,
            @Nullable String revision,
            @Nullable String lastActivityKind) {
        public Preview(ProviderReference reference, @Nullable Instant lastActivityAt, @Nullable String revision) {
            this(reference, lastActivityAt, revision, null);
        }
    }

    default Map<Long, Preview> preview(long workspaceId, long accountId, Collection<ItemRef> items) {
        var result = new HashMap<Long, Preview>();
        references(workspaceId, accountId, items)
                .forEach((id, reference) -> result.put(id, new Preview(reference, null, null)));
        return result;
    }
}
