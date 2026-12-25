package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import java.util.Set;

public record ItemEventDefinition(
        ItemEventName name,
        String displayName,
        Set<EventTypeKey> producedBy,
        ItemVersionScheme versionScheme,
        boolean recommendedForAuthoring,
        boolean bindableForAuthoring,
        OccasionKind occasion) {
    public ItemEventDefinition {
        producedBy = Set.copyOf(producedBy);
    }
}
