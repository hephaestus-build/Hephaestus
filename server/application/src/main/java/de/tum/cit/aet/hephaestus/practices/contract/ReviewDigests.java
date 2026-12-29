package de.tum.cit.aet.hephaestus.practices.contract;

import java.util.Map;
import java.util.Set;

/**
 * Compares the checks of saved practice versions for trials and review output.
 * {@link Practices#meanings} says which versions expect the same.
 */
public interface ReviewDigests {
    /** The versions of each practice that ask the same question with the same workflow package. */
    Map<Long, Set<Long>> sameQuestion(long workspaceId, Set<Long> versionIds);
}
