package de.tum.cit.aet.hephaestus.practices.contract;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Workspace reads for the Mentor and research. A missing or foreign ID has no answer. */
public interface Practices {
    Map<Long, PresentPractice> facts(long workspaceId, Set<Long> practiceIds);

    Map<Long, VersionFacts> versions(long workspaceId, Set<Long> versionIds);

    /** Matches both slugs when supplied, also for drafts. No filter gives no matches. */
    List<PracticeStop> bySlug(long workspaceId, @Nullable String practiceSlug, @Nullable String groupSlug);

    Map<Long, Instant> questionChangedAt(long workspaceId, Set<Long> versionIds);

    String workspaceFeedbackMode(long workspaceId);

    List<CatalogPractice> list(long workspaceId);

    Map<Long, FeedbackContext> feedbackContext(long workspaceId, Set<Long> versionIds);

    BundleMatch bundleMatches(long workspaceId, Set<Long> practiceIds, Set<Long> versionIds);
}
