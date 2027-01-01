package de.tum.cit.aet.hephaestus.context.entities.items.spi;

/**
 * @param oncePerVersion whether a version of the item has at most one event of this name. An event that can happen again
 *     at the same version, such as a review request, needs the provider event's own identity in each occasion.
 */
public record ItemEventDefinition(
        ItemEventName name,
        String displayName,
        Trigger trigger,
        ItemVersionScheme versionScheme,
        boolean recommendedForAuthoring,
        boolean bindableForAuthoring,
        OccasionKind occasion,
        Signal signal,
        boolean oncePerVersion) {
    /** Providers declare which observation starts each occasion. Other events are named by the source itself. */
    public enum Signal {
        OPENED,
        READY,
        VERSION,
        CLOSED,
        MERGED,
        ARCHIVED,
        OTHER;

        public boolean terminal() {
            return this == CLOSED || this == MERGED || this == ARCHIVED;
        }
    }

    public enum Trigger {
        PROVIDER,
        SCHEDULED
    }
}
