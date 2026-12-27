package de.tum.cit.aet.hephaestus.practices.contract;

import java.util.Set;

/**
 * Which versions of a practice expect the same, also if their checks differ. This decides whether a result still counts
 * and what it is compared with. Drafts and proposed versions are included.
 */
public interface PracticeMeanings {
    /** Those of these versions that expect the same as the version that their practice has now. */
    Set<Long> withCurrentMeaning(long workspaceId, Set<Long> versionIds);

    /** The meaning key of each version of these practices. */
    MeaningKeys keys(long workspaceId, Set<Long> practiceIds);
}
