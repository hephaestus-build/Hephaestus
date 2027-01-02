package de.tum.cit.aet.hephaestus.reviews.findings.spi;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * The key of a problem: {@code key:} and the key that the workflow chose, or a digest of its first quote. A key is not
 * unique across practices, items or subjects, so a reader matches it within one of each.
 */
public interface ProblemIdentityQuery {
    /** The key of each of {@code problemIds} in the workspace, by problem id. */
    Map<UUID, String> identities(long workspaceId, Collection<UUID> problemIds);
}
