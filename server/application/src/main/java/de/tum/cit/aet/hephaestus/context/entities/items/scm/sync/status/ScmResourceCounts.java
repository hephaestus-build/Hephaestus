package de.tum.cit.aet.hephaestus.context.entities.items.scm.sync.status;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResourceCount;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One repository's mirrored row counts, per entity class.
 *
 * @param issues         pure issues (pull requests excluded)
 * @param pullRequests   pull / merge requests
 * @param issueComments  comments on issues and pull requests
 * @param reviews        pull-request review decisions
 * @param reviewComments inline review comments
 * @param commits        commits
 */
public record ScmResourceCounts(
        long issues, long pullRequests, long issueComments, long reviews, long reviewComments, long commits) {
    private static final ScmResourceCounts EMPTY = new ScmResourceCounts(0, 0, 0, 0, 0, 0);

    public static ScmResourceCounts empty() {
        return EMPTY;
    }

    /** The headline {@code itemCount}: issues + pull requests, matching what the sync calls an "item". */
    public long headlineItemCount() {
        return issues + pullRequests;
    }

    /**
     * Renders to the SPI breakdown, in the order the classes are synced (issues, then pull requests,
     * then the nested classes that ride along with them, then commits) — which is also the order in
     * which a stalled class shows up as an unexpectedly old sibling watermark.
     *
     * <p>Each {@code *SyncedAt} is the watermark for that class alone. Pass {@code null} for any
     * class whose freshness the provider does not persist: absent is honest, whereas substituting a
     * sibling's timestamp would claim exactly the freshness this breakdown exists to disprove.
     */
    public List<SyncResourceCount> toSyncResourceCounts(
            @Nullable Instant issuesSyncedAt, @Nullable Instant pullRequestsSyncedAt) {
        List<SyncResourceCount> counts = new ArrayList<>(6);
        counts.add(new SyncResourceCount(SyncResourceCount.KEY_ISSUES, "Issues", issues, issuesSyncedAt));
        counts.add(new SyncResourceCount(
                SyncResourceCount.KEY_PULL_REQUESTS, "Pull requests", pullRequests, pullRequestsSyncedAt));
        // Comments, reviews and review comments are fetched nested inside the issue and PR pages —
        // no independent watermark column exists for them, so they report none.
        counts.add(new SyncResourceCount(SyncResourceCount.KEY_ISSUE_COMMENTS, "Comments", issueComments, null));
        counts.add(new SyncResourceCount(SyncResourceCount.KEY_REVIEWS, "Reviews", reviews, null));
        counts.add(
                new SyncResourceCount(SyncResourceCount.KEY_REVIEW_COMMENTS, "Review comments", reviewComments, null));
        counts.add(new SyncResourceCount(SyncResourceCount.KEY_COMMITS, "Commits", commits, null));
        return List.copyOf(counts);
    }
}
