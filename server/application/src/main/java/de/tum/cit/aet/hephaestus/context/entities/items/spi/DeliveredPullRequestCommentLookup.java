package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.connections.contract.SourceControlContract;
import java.util.Set;

/**
 * Feedback matches its recorded provider identity, whatever became of the feedback since. A command answer
 * matches a trailing reply marker by key against comments on this pull request in this workspace.
 */
@SourceControlContract
public interface DeliveredPullRequestCommentLookup {
    CommentIds findForPullRequest(long workspaceId, long pullRequestId);

    /** Native ids of the mirrored ordinary comments ({@code general}), line comments ({@code inline}) and submitted reviews ({@code reviews}). */
    record CommentIds(Set<Long> general, Set<Long> inline, Set<Long> reviews, Set<Long> inlineFeedback) {
        /** Provider receipts identify feedback only. */
        public CommentIds(Set<Long> general, Set<Long> inline, Set<Long> reviews) {
            this(general, inline, reviews, inline);
        }
    }
}
