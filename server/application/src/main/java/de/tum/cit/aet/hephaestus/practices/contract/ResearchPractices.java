package de.tum.cit.aet.hephaestus.practices.contract;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * What a research dataset needs from Practices. An unknown id, or the id of another workspace, has no answer. The
 * answers have no order. Each question reads in the transaction of its caller, so one dataset has one snapshot.
 *
 * <p>The answers are input for the dataset, not its content: the dataset withholds the slug of a practice that this
 * release does not ship, and each digest that does not match.
 */
public interface ResearchPractices {
    List<ResearchPractice> practices(long workspaceId, Set<Long> practiceIds);

    List<ResearchVersion> versions(long workspaceId, Set<Long> versionIds);

    /**
     * Slug → the definition that this release ships under it. It comes from the bundled catalog only, never from the
     * effective catalog, which an instance can change.
     */
    Map<String, ShippedDefinition> shipped();

    /** @param catalogSlug the catalog practice that it was created from; null for one that the workspace wrote itself */
    record ResearchPractice(long id, @Nullable String catalogSlug) {}

    record ResearchVersion(long id, long practiceId, String reviewDigest) {}

    /** The review digest and the public criteria of a definition. */
    record ShippedDefinition(String reviewDigest, String criteria) {}
}
