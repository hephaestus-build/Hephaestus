package de.tum.cit.aet.hephaestus.context.entities.items.spi;

public record ItemEventDefinition(
        ItemEventName name,
        String displayName,
        Trigger trigger,
        ItemVersionScheme versionScheme,
        boolean recommendedForAuthoring,
        boolean bindableForAuthoring,
        OccasionKind occasion,
        Signal signal) {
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
