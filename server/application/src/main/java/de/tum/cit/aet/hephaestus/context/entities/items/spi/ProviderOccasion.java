package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput.Part;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput.ProviderTime;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** A selected provider change, published inside the transaction that verified the connection and the item.
 * A local sync can observe the row before its native revision is available.
 *
 * @param occurredAt when the act happened, as the provider dates exactly this act, or null
 * @param changes what the act changed on this item
 * @param part the part of the item that the act is about, such as one review, or null for the whole item */
public record ProviderOccasion(
        ItemRef item,
        EventType name,
        @Nullable ProviderVersion nativeRevision,
        @Nullable Instant occurredAt,
        FoundBy foundBy,
        @Nullable Long actorUserId,
        @Nullable String sourceKey,
        @Nullable ProviderTime providerTime,
        List<ItemEventChange> changes,
        @Nullable Part part) {
    /** An act of which Hephaestus does not know what it changed. */
    public ProviderOccasion(
            ItemRef item,
            EventType name,
            @Nullable ProviderVersion nativeRevision,
            @Nullable Instant occurredAt,
            FoundBy foundBy,
            @Nullable Long actorUserId,
            @Nullable String sourceKey,
            @Nullable ProviderTime providerTime) {
        this(item, name, nativeRevision, occurredAt, foundBy, actorUserId, sourceKey, providerTime, List.of(), null);
    }

    public long workspaceId() {
        return item.workspaceId();
    }

    public ProviderOccasion {
        if (item.connectionId() == null)
            throw new IllegalArgumentException("The occasion needs the selected provider item");
    }
}
