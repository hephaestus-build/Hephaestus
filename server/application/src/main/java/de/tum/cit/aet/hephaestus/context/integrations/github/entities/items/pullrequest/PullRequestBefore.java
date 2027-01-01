package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.events.GitHubPayloads;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * What Hephaestus knew of a pull request before a write, to tell what happened to it since. A webhook names one event;
 * a sync, or a webhook that follows a lost one, only shows the result (sync-lifecycle.mdx § A redelivered or older
 * payload changes nothing). An unknown fact is null: a write that learns it found no change.
 */
public record PullRequestBefore(
        boolean open,
        @Nullable Boolean merged,
        @Nullable Boolean draft,
        @Nullable String head) {

    /** Taken before the write, because the write can replace the state of {@code stored}. */
    public static PullRequestBefore of(PullRequest stored) {
        String head = stored.getHeadRefOid();
        return new PullRequestBefore(
                stored.getState() == GitHubWork.State.OPEN,
                stored.mergeKnown() ? merged(stored) : null,
                // A row that a GitHub comment created has no head, and says "not a draft" without knowing it.
                (stored.isDraft() || head != null) ? stored.isDraft() : null,
                head);
    }

    /** The events between this state and {@code now}, each under the identity that its own webhook gives it. */
    public List<ScmDomainEvent.PullRequestEvent> eventsUntil(PullRequest now, EventContext context) {
        var data = GitHubPayloads.pullRequestData(now);
        var events = new ArrayList<ScmDomainEvent.PullRequestEvent>();
        String newHead = now.getHeadRefOid();
        if (head != null && newHead != null && !head.equals(newHead)) {
            events.add(new ScmDomainEvent.PullRequestSynchronized(
                    data, context.withSourceKey(ScmEventIdentity.push(now.getId(), head, newHead))));
        }
        if (draft != null && draft != now.isDraft()) {
            events.add(
                    draft
                            ? new ScmDomainEvent.PullRequestReady(data, dated(now, "ready", context))
                            : new ScmDomainEvent.PullRequestDrafted(data, dated(now, "draft", context)));
        }
        boolean nowOpen = now.getState() == GitHubWork.State.OPEN;
        if (!open && nowOpen) {
            events.add(new ScmDomainEvent.PullRequestReopened(data, dated(now, "reopened", context)));
        }
        if (open && !nowOpen) {
            events.add(new ScmDomainEvent.PullRequestClosed(data, merged(now), context));
        }
        if (Objects.equals(merged, false) && merged(now)) {
            events.add(new ScmDomainEvent.PullRequestMerged(data, context));
        }
        return events;
    }

    private static EventContext dated(PullRequest now, String name, EventContext context) {
        return context.withSourceKey(ScmEventIdentity.transition(now.getId(), name, now.getUpdatedAt()));
    }

    /** GitHub's webhook stores a merge as closed and merged, a sync as merged. */
    private static boolean merged(PullRequest pull) {
        return pull.isMerged() || pull.getState() == GitHubWork.State.MERGED;
    }
}
