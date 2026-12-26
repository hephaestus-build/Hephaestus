package de.tum.cit.aet.hephaestus.practices.contract;

import java.util.Set;

/** Which versions of a practice ask for the same review. Drafts and proposed versions are included. */
public interface ReviewDigests {
    /** Those of these versions that have the review digest of the version that their practice has now. */
    Set<Long> withCurrentDigest(long workspaceId, Set<Long> versionIds);

    /** The key of each version of these practices. Versions that ask for the same review have the same key. */
    PracticeReviewKeys reviewKeys(long workspaceId, Set<Long> practiceIds);
}
