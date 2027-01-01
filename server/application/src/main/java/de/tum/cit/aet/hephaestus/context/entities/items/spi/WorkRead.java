package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.access.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.AccessParameters;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Work kept in this workspace by the same reader that opens its live parts. */
public interface WorkRead<T, P, A extends AccessParameters> extends Integration.Read<T, P, A> {
    WorkPins pins();

    ItemSourceAccess permissions();

    default Optional<ItemChecksSource> checks() {
        return Optional.empty();
    }

    default Optional<ReviewRequestReason> hold(ItemSnapshot pinned, @Nullable UUID eventId) {
        return Optional.empty();
    }

    default boolean paused(ItemRef item) {
        return false;
    }
}
