package de.tum.cit.aet.hephaestus.mentoring.basis;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * The immutable inputs of one private call. All its pieces share them, even pieces about different practices.
 * The admitted results carry the custody of the captured work. The trace stores ids, never the people themselves.
 */
public record PrivateSources(Set<UUID> results, Set<UUID> feedback, boolean complete) {
    public PrivateSources {
        results = Set.copyOf(results);
        feedback = Set.copyOf(feedback);
    }

    /** A restarted session may still publish a draft checked during its first read. */
    public PrivateSources union(PrivateSources other) {
        var allResults = new HashSet<>(results);
        allResults.addAll(other.results);
        var allFeedback = new HashSet<>(feedback);
        allFeedback.addAll(other.feedback);
        return new PrivateSources(allResults, allFeedback, complete && other.complete);
    }
}
