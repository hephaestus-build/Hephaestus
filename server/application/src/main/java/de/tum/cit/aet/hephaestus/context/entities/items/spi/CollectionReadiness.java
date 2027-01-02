package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.List;
import java.util.function.LongPredicate;

public interface CollectionReadiness {
    List<State> active(long workspaceId, LongPredicate readable);

    record State(long connectionId, boolean usable, boolean selected, boolean firstRead, boolean failed) {}
}
