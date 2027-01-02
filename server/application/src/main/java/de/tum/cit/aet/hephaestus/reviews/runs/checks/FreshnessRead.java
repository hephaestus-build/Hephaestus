package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * A freshness read: the currentness of each claim, from its pinned revision and the versions of the parts it read. The practice review glossary § Currentness defines both terms.
 */
interface FreshnessRead {
    Map<UUID, Currentness> currentness(long workspaceId, Collection<CheckFreshness.Claim> claims);

    /** Runs {@code read} as one read of the workspace's sources, as {@link CheckFreshness#asOneRead} describes. */
    default <T> T asOneRead(long workspaceId, Supplier<T> read) {
        return read.get();
    }
}
