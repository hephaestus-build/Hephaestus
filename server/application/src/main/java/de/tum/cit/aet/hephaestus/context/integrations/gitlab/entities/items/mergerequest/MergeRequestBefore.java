package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.events.GitLabPayloads;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What Hephaestus knew of a merge request before a write, to tell what happened to it since. A sync only shows the
 * result (sync-lifecycle.mdx § A redelivered or older payload changes nothing). An unknown fact is null: a write that
 * learns it found no change. A row that was only named knows nothing.
 */
public record MergeRequestBefore(
        @Nullable Boolean open,
        @Nullable Boolean merged,
        @Nullable Boolean draft,
        @Nullable String head) {

    /** Taken before the write, because the write replaces the state of {@code stored}. */
    public static MergeRequestBefore of(MergeRequest stored) {
        if (stored.getState() == null || stored.getTitle() == null)
            return new MergeRequestBefore(null, null, null, null);
        String head = stored.getHeadSha();
        return new MergeRequestBefore(
                stored.isOpen(), stored.isMerged(), (stored.isDraft() || head != null) ? stored.isDraft() : null, head);
    }

    /** The events between this state and {@code now}, each under the identity that its own webhook gives it. */
    public List<ScmDomainEvent.PullRequestEvent> eventsUntil(MergeRequest now, EventContext context) {
        var data = GitLabPayloads.pullRequest(now);
        var events = new ArrayList<ScmDomainEvent.PullRequestEvent>();
        String newHead = now.getHeadSha();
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
        if (Boolean.FALSE.equals(open) && now.isOpen()) {
            events.add(new ScmDomainEvent.PullRequestReopened(data, dated(now, "reopened", context)));
        }
        if (Boolean.TRUE.equals(open) && !now.isOpen()) {
            events.add(new ScmDomainEvent.PullRequestClosed(data, now.isMerged(), context));
        }
        if (Boolean.FALSE.equals(merged) && now.isMerged()) {
            events.add(new ScmDomainEvent.PullRequestMerged(data, context));
        }
        return events;
    }

    private static EventContext dated(MergeRequest now, String name, EventContext context) {
        return context.withSourceKey(ScmEventIdentity.transition(now.getId(), name, now.getUpdatedAt()));
    }
}
