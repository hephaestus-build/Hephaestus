package de.tum.cit.aet.hephaestus.work.scm.events;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * The identity of one provider event on an item: its source key. The webhook, a late or repeated delivery and the sync
 * derive the same key for the same change. Thus the occasion of the event is recorded once (sync-lifecycle.mdx § A
 * redelivered or older payload changes nothing).
 */
public final class ScmEventIdentity {

    private ScmEventIdentity() {}

    /** A change of state, such as ready, draft or reopened, at the moment the provider dates it. */
    public static @Nullable String transition(long itemId, String name, @Nullable Instant at) {
        return at == null ? null : itemId + ":" + name + ":" + at;
    }

    /** The submission of a review that its provider submits once: every later report of the review is the same one. */
    public static String submission(long reviewId) {
        return reviewId + ":submitted";
    }

    /**
     * A push: the move from one head commit to the next. A force-push back to an earlier head is a new move; a
     * redelivery of the same push is the same one.
     */
    public static String push(long itemId, @Nullable String before, String after) {
        return itemId + ":push:" + (before == null ? "" : before) + ".." + after;
    }

    /**
     * Checks of a head that settled with one set of runs. A re-run ends at another time, so it is a new settling, also
     * when its results match an earlier one (red, green, red). A repeated, reordered or lagging read of runs that already
     * ended is the same settling.
     */
    public static String checks(long itemId, String sha, String runsDigest) {
        return itemId + ":checks:" + sha + ":" + runsDigest;
    }

    /**
     * The identity of {@code event}. A close or a merge is identified by the moment that the event stores,
     * which every path stores alike; any other event carries the identity its producer gave it, or none.
     */
    public static @Nullable String of(ScmDomainEvent.ContextualEvent event) {
        return switch (event) {
            case ScmDomainEvent.PullRequestMerged merged ->
                transition(
                        merged.pullRequest().id(),
                        "merged",
                        merged.pullRequest().mergedAt());
            case ScmDomainEvent.PullRequestClosed closed ->
                closed.wasMerged()
                        ? transition(
                                closed.pullRequest().id(),
                                "merged",
                                closed.pullRequest().mergedAt())
                        : transition(
                                closed.pullRequest().id(),
                                "closed",
                                closed.pullRequest().closedAt());
            case ScmDomainEvent.IssueClosed closed ->
                transition(closed.issue().id(), "closed", closed.issue().closedAt());
            default -> event.context().sourceKey();
        };
    }

    /**
     * Whether {@code event} is already part of the newest recorded event of its name, {@code recorded}. A sync sees only
     * the result of what it missed: it records several pushes as one, and it dates a ready by the last update. So the
     * webhook of one of them can arrive later with another key:
     *
     * <ul>
     *   <li>A push, if the recorded push ends at the stored head. A push that no event records yet moves that head.
     *   <li>A ready, if the recorded one is not older.
     * </ul>
     */
    public static boolean covers(@Nullable String recorded, ScmDomainEvent.ContextualEvent event) {
        String key = of(event);
        if (recorded == null || key == null) return false;
        return switch (event) {
            case ScmDomainEvent.PullRequestSynchronized push -> {
                String head = push.pullRequest().headRefOid();
                yield head != null && recorded.endsWith(".." + head);
            }
            case ScmDomainEvent.PullRequestReady ready -> {
                String prefix = ready.pullRequest().id() + ":ready:";
                yield recorded.startsWith(prefix)
                        && key.startsWith(prefix)
                        && !Instant.parse(recorded.substring(prefix.length()))
                                .isBefore(Instant.parse(key.substring(prefix.length())));
            }
            default -> false;
        };
    }
}
