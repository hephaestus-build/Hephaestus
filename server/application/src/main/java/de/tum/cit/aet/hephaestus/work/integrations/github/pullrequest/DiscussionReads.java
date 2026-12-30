package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest;

import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The follow-up reads of one sync run: the lists that a work item's first page left to read, and what came of them. A
 * work item stays recorded as not read whole until each of its lists reached its end.
 */
public final class DiscussionReads {
    private final Map<Long, String> versions = new HashMap<>();
    private final Map<Long, Integer> open = new HashMap<>();
    private final Set<Long> stopped = new HashSet<>();
    private SyncResult.Status worst = SyncResult.Status.COMPLETED;
    private boolean rateLimited;

    public void start(
            PullRequestRepository pulls,
            long id,
            boolean threadsWhole,
            boolean comments,
            boolean reviews,
            boolean threads) {
        int lists = (comments ? 1 : 0) + (reviews ? 1 : 0) + (threads ? 1 : 0);
        if (!threadsWhole || lists == 0) {
            pulls.recordDiscussionRead(id, threadsWhole);
            return;
        }
        open.merge(id, lists, Integer::sum);
        pulls.startDiscussionPages(id).ifPresent(version -> versions.put(id, version));
    }

    public void record(long pullRequestId, SyncResult read) {
        open.merge(pullRequestId, -1, Integer::sum);
        if (read.status() != SyncResult.Status.COMPLETED) stop(pullRequestId, read.status());
    }

    /** A read of this work item ended before its list did, in a way that no follow-up settles. */
    public void stop(long pullRequestId, SyncResult.Status status) {
        stopped.add(pullRequestId);
        stop(status);
    }

    void stop(SyncResult.Status status) {
        if (status.isWorseThan(worst)) worst = status;
        rateLimited |= status == SyncResult.Status.ABORTED_RATE_LIMIT;
    }

    /** Whether a rate limit ended a read, so that the run stops asking until its window is read again. */
    public boolean rateLimited() {
        return rateLimited;
    }

    public void settle(PullRequestRepository pullRequests) {
        open.forEach((id, lists) -> {
            String version = versions.get(id);
            if (lists == 0 && version != null && !stopped.contains(id))
                pullRequests.completeDiscussionRead(id, version);
        });
    }

    public SyncResult.Status status() {
        return worst;
    }
}
