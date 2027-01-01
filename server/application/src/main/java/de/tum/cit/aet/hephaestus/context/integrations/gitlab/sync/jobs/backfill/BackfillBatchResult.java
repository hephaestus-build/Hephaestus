package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.backfill;

import org.jspecify.annotations.Nullable;

/**
 * Result of a single backfill batch (one pagination round) for a repository.
 * Used by both GitLab issue and merge request historical backfill.
 *
 * @param count       number of items processed in this batch
 * @param minIid      lowest IID (internal ID) seen in this batch (-1 if none)
 * @param maxIid      highest IID seen in this batch (-1 if none)
 * @param nextCursor  pagination cursor for the next batch, null if complete
 * @param complete    true if there are no more pages to fetch
 * @param aborted     true if the batch was aborted due to an error
 * @param skipped     number of items that could not be stored
 * @param retryCursor when {@code skipped > 0}, the cursor that read the page of the first skipped item
 *                    ({@code null} for the first page of history)
 */
public record BackfillBatchResult(
        int count,
        int minIid,
        int maxIid,
        @Nullable String nextCursor,
        boolean complete,
        boolean aborted,
        int skipped,
        @Nullable String retryCursor) {

    /** A batch that stored every item it read. */
    public BackfillBatchResult(
            int count, int minIid, int maxIid, @Nullable String nextCursor, boolean complete, boolean aborted) {
        this(count, minIid, maxIid, nextCursor, complete, aborted, 0, null);
    }

    public static BackfillBatchResult abortedWithError() {
        return new BackfillBatchResult(0, -1, -1, null, false, true);
    }
}
