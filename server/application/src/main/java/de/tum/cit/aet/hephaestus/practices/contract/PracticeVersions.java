package de.tum.cit.aet.hephaestus.practices.contract;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Practices as values. A result names the version that it was checked with, and that version never changes. The practice
 * can have a newer version by now, so each call answers for one of the two. An ID that is unknown, or that belongs to
 * another workspace, is missing from the answer.
 */
public interface PracticeVersions {
    /**
     * The versions with these IDs as they were saved, also a proposed version and a version of a draft. The map lists them
     * by the slug of their practice and then by their title, in the order of the database.
     */
    Map<Long, VersionFacts> versions(long workspaceId, Set<Long> versionIds);

    /**
     * The practices with these IDs as they are now, drafts included: {@link PresentPractice#inUse()} tells them apart.
     * The map lists them by slug, in the order of the database.
     */
    Map<Long, PresentPractice> practices(long workspaceId, Set<Long> practiceIds);

    /**
     * The IDs of the practices with this slug, in the group with this slug, drafts included. With both, one
     * practice must match both. Without both, the answer is empty.
     */
    Set<Long> matching(long workspaceId, @Nullable String practiceSlug, @Nullable String groupSlug);

    /** The slug of each practice with one of these IDs, drafts included. */
    Map<Long, String> slugs(long workspaceId, Set<Long> practiceIds);

    /** Whether the workspace has a group with this slug, also one that is hidden from the standings. */
    boolean hasGroup(long workspaceId, String slug);

    /** The kind of item that each version scans, by its name. Empty for a version that scans nothing. */
    Map<Long, Optional<String>> scannedKinds(long workspaceId, Set<Long> versionIds);

    /** Those of these versions that have the review digest of the version that their practice has now. */
    Set<Long> withCurrentDigest(long workspaceId, Set<Long> versionIds);

    /** Which versions of these practices ask for the same review, drafts and proposed versions included. */
    PracticeReviewKeys reviewKeys(long workspaceId, Set<Long> practiceIds);

    /**
     * When the practice of each version first got a later version with another review digest. A proposed version does not
     * count as a later one. A version whose practice still asks the same is missing from the answer.
     */
    Map<Long, Instant> questionChangedAt(long workspaceId, Set<Long> versionIds);

    /**
     * For each version, the versions of its practice that ask the model the same question, proposed ones and itself
     * included. Two accepted pins of the same sources ask the same. A version that the workspace lacks is absent.
     */
    Map<Long, Set<Long>> sameQuestion(long workspaceId, Set<Long> versionIds);
}
