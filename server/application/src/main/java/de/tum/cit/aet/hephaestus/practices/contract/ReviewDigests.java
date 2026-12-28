package de.tum.cit.aet.hephaestus.practices.contract;

import java.util.Map;
import java.util.Set;

/**
 * Which versions of a practice are the same check. This decides only whether an earlier result can be used in place of a
 * new check. {@link Practices#meanings} says which versions expect the same.
 */
public interface ReviewDigests {
    /**
     * The versions of the practice that have the review digest and the workflow package of this version, itself included.
     * Drafts and proposed versions are included. Empty for a version that the workspace lacks.
     */
    Set<Long> withSameDigest(long workspaceId, long versionId);

    /** The versions of each practice that ask the same question with the same workflow package. */
    Map<Long, Set<Long>> sameQuestion(long workspaceId, Set<Long> versionIds);
}
