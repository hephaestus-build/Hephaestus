package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.AccessParameters;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Work kept in this workspace by the same reader that opens its live parts. */
public interface WorkRead<A extends AccessParameters> extends Integration.Read<A> {
    WorkPins pins();

    ItemSourceAccess permissions();

    default Optional<ItemChecksSource> checks() {
        return Optional.empty();
    }

    default Optional<ReviewRequestReason> hold(ItemSnapshot pinned, @Nullable UUID eventId) {
        return Optional.empty();
    }

    /** Whether the tool itself holds this item, apart from a pause of its connection. */
    default boolean paused(ItemRef item) {
        return false;
    }
}
