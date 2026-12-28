package de.tum.cit.aet.hephaestus.practices.contract;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Practice reads for feedback, conversations, and research on the server. */
public interface FeedbackPractices {
    FeedbackMode workspaceFeedbackMode(long workspaceId);

    List<CatalogPractice> list(long workspaceId);

    Map<Long, FeedbackContext> feedbackContext(long workspaceId, Set<Long> versionIds);

    BundleMatch bundleMatches(long workspaceId, Set<Long> practiceIds, Set<Long> versionIds);
}
