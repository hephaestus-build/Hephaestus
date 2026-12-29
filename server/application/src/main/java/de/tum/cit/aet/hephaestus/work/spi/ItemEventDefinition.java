package de.tum.cit.aet.hephaestus.work.spi;

public record ItemEventDefinition(
        ItemEventName name,
        String displayName,
        Trigger trigger,
        ItemVersionScheme versionScheme,
        boolean recommendedForAuthoring,
        boolean bindableForAuthoring,
        OccasionKind occasion) {
    public enum Trigger {
        PROVIDER,
        SCHEDULED
    }
}
