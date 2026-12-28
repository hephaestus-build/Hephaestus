package de.tum.cit.aet.hephaestus.practices.contract;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Workspace reads for practices and their saved versions. A missing or foreign ID has no answer. */
public interface Practices {
    Map<Long, PresentPractice> practices(long workspaceId, Set<Long> practiceIds);

    /** Practices in use, including stopped practices, by slug. */
    List<PresentPractice> inUse(long workspaceId);

    /** Groups by position, then by name, including hidden groups. */
    List<PresentPractice.Group> groups(long workspaceId);

    Map<Long, Long> meaningKeysAt(long workspaceId, Set<Long> practiceIds, Instant at);

    MeaningKeys meanings(long workspaceId, Set<Long> practiceIds);

    Map<Long, VersionFacts> versions(long workspaceId, Set<Long> versionIds);

    /** Matches both slugs when supplied, also for drafts. No filter gives no matches. */
    Set<Long> bySlug(long workspaceId, @Nullable String practiceSlug, @Nullable String groupSlug);

    /**
     * When a version with another meaning key first came into use after each version was in use at that time. A version
     * can come into use again, so the time says which use counts. A version that was never in use counts from its
     * number. A version after which no other meaning key came into use is missing from the answer.
     */
    Map<VersionAt, Instant> questionChangedAt(long workspaceId, Set<VersionAt> versions);

    /** The versions of each practice that ask the same question with the same workflow package. */
    Map<Long, Set<Long>> sameQuestion(long workspaceId, Set<Long> versionIds);

    FeedbackMode workspaceFeedbackMode(long workspaceId);

    List<CatalogPractice> list(long workspaceId);

    Map<Long, FeedbackContext> feedbackContext(long workspaceId, Set<Long> versionIds);

    BundleMatch bundleMatches(long workspaceId, Set<Long> practiceIds, Set<Long> versionIds);
}
