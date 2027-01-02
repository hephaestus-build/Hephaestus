package de.tum.cit.aet.hephaestus.context.entities.items.spi;

/** What the provider itself reports as the ID and the full path of a repository. */
public record RepositoryIdentity(long nativeId, String fullPath) {
    public RepositoryIdentity {
        if (nativeId <= 0) throw new IllegalArgumentException("A repository requires a positive provider ID");
    }
}
