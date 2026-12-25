package de.tum.cit.aet.hephaestus.workspaces.spi;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * What a team review setup needs to know about the practices it names (ADR 0165), from the modules that own practices
 * and reviews. Setup management holds the team and the practices first; each call reads in the caller's transaction.
 */
public interface TeamReviewSetupPractices {

    /** The id of each named practice in use, by slug. A slug that names no practice in use has no entry. */
    Map<String, Long> inUse(long workspaceId, Collection<String> slugs);

    /**
     * The slug of each of these practices that is in use, by ID, in the order of the slugs. A draft, an unknown ID and
     * a practice of another workspace have no entry.
     */
    Map<Long, String> slugsInUse(long workspaceId, Set<Long> practiceIds);

    /** The practice in use, held so that its delete waits for the caller's transaction or came before it. */
    Optional<HeldPractice> holdInUse(long workspaceId, long practiceId);

    record HeldPractice(String slug, String kind) {}

    /** Whether Hephaestus reviews these practices, all of one item kind, on team work of that kind. */
    Verdict review(long workspaceId, String kind, Collection<Long> practiceIds);

    /**
     * @param teamWork whether the kind is team work with a reviewable descriptor
     * @param unreviewedSlugs the sorted slugs of the practices that the review gate never selects for the kind; empty
     *     unless the kind is team work
     */
    record Verdict(boolean teamWork, List<String> unreviewedSlugs) {
        public Verdict {
            unreviewedSlugs = List.copyOf(unreviewedSlugs);
        }
    }
}
