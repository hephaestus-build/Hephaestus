package de.tum.cit.aet.hephaestus.context.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

public record ItemEventView(
        long itemId,
        ItemKind kind,
        EventType name,
        @Nullable String itemVersion,
        @Nullable Stop stop,
        Instant recordedAt) {
    /** A source fact that prevents another attempt to follow the event. */
    public enum Stop {
        DUPLICATE_VERSION,
        VERSION_MOVED,
        NO_RECORD,
        REMOVED,
        ARRIVED_LATE,
        TIME_UNKNOWN
    }
}
