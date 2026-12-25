package de.tum.cit.aet.hephaestus.practices.contract;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

/**
 * Practices as values. A result names the version that it was checked with, and that version never changes. The practice
 * can have a newer version by now, so each call answers for one of the two. An ID that is unknown, or that belongs to
 * another workspace, is missing from the answer.
 */
public interface PracticeVersions {
    /** The versions with these IDs as they were saved, also a proposed version and a version of a draft. */
    Map<Long, VersionFacts> versions(long workspaceId, Set<Long> versionIds);

    /** The practices with these IDs as they are now, drafts included: {@link PresentPractice#inUse()} tells them apart. */
    Map<Long, PresentPractice> practices(long workspaceId, Set<Long> practiceIds);

    /**
     * When the practice of each version first got a later version with another review digest. A proposed version does not
     * count as a later one. A version whose practice still asks the same is missing from the answer.
     */
    Map<Long, Instant> questionChangedAt(long workspaceId, Set<Long> versionIds);
}
