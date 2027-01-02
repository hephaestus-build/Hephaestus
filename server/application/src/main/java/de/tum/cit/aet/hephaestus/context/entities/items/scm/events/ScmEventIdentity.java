package de.tum.cit.aet.hephaestus.context.entities.items.scm.events;

import java.time.Instant;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * The identity of one provider event on an item: its source key. The webhook, a late or repeated delivery and the sync
 * derive the same key for the same change. Thus the occasion of the event is recorded once (sync-lifecycle.mdx § A
 * redelivered or older payload changes nothing).
 */
public final class ScmEventIdentity {

    private static final String PUSH = ":push:";
    private static final Pattern COMMIT = Pattern.compile("[0-9a-f]{40}|[0-9a-f]{64}");

    private ScmEventIdentity() {}

    /** A change of state, such as ready, draft or reopened, at the moment the provider dates it. */
    public static @Nullable String transition(long itemId, String name, @Nullable Instant at) {
        return at == null ? null : itemId + ":" + name + ":" + at;
    }

    /**
     * A push: the move from one head commit to the next. A force-push back to an earlier head is a new move; a
     * redelivery of the same push is the same one.
     */
    public static String push(long itemId, @Nullable String before, String after) {
        return itemId + PUSH + (before == null ? "" : before) + ".." + after;
    }

    /**
     * The heads of a {@link #push} key, or null for another key. A webhook can leave out the head before the push, and
     * the key then holds no commit in its place.
     */
    public static @Nullable Push pushed(@Nullable String key) {
        if (key == null) return null;
        int at = key.indexOf(PUSH);
        if (at < 0) return null;
        String heads = key.substring(at + PUSH.length());
        int dots = heads.indexOf("..");
        String before = heads.substring(0, dots);
        return new Push(COMMIT.matcher(before).matches() ? before : null, heads.substring(dots + 2));
    }

    /** @param before the head before the push, or null if nobody knows it */
    public record Push(@Nullable String before, String after) {}

    /**
     * A review that is asked of one person or one team, or the removal of such a request.
     *
     * @param reviewer our id of the person, or the provider's id of the team
     */
    public static String request(long itemId, String name, boolean team, long reviewer, Instant at) {
        return itemId + ":" + name + ":" + (team ? "team:" : "person:") + reviewer + ":" + at;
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
     * The identity of {@code event}. A submitted or a dismissed review is identified by itself: neither happens twice. A close or a
     * merge is identified by the moment that the event stores, which every path stores alike; any other event carries the identity its producer gave it, or none.
     */
    public static @Nullable String of(ScmDomainEvent.ContextualEvent event) {
        return switch (event) {
            case ScmDomainEvent.ReviewSubmitted submitted -> submitted.review().id() + ":submitted";
            case ScmDomainEvent.ReviewDismissed dismissed -> dismissed.review().id() + ":dismissed";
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
     * the result of what it missed: it records several pushes as one, and it dates a ready, a return to draft and a reopening by the last update. So the
     * webhook of one of them can arrive later with another key:
     *
     * <ul>
     *   <li>A push, if the recorded push ends at the stored head. A push that no event records yet moves that head.
     *   <li>One of the others, if the recorded one is not older.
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
            case ScmDomainEvent.PullRequestReady ready ->
                notOlder(recorded, key, ready.pullRequest().id() + ":ready:");
            case ScmDomainEvent.PullRequestDrafted drafted ->
                notOlder(recorded, key, drafted.pullRequest().id() + ":draft:");
            case ScmDomainEvent.PullRequestReopened reopened ->
                notOlder(recorded, key, reopened.pullRequest().id() + ":reopened:");
            default -> false;
        };
    }

    private static boolean notOlder(String recorded, String key, String prefix) {
        return recorded.startsWith(prefix)
                && key.startsWith(prefix)
                && !Instant.parse(recorded.substring(prefix.length()))
                        .isBefore(Instant.parse(key.substring(prefix.length())));
    }
}
