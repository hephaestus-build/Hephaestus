package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.CommentErasure;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.DeletedComments;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A deleted comment names itself by the number that GitHub gave it. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubCommentErasure {
    private final CommentErasure copies;
    private final DeletedComments comments;

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleted(ScmDomainEvent.ReviewCommentDeleted event) {
        var workspace = event.context().scopeId();
        if (workspace == null || !event.context().isGitHub()) return;
        comments.mark(workspace, event.pullRequestId(), List.of("review:" + event.commentId()));
        copies.erase(workspace, event.pullRequestId(), event.commentId(), true);
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleted(ScmDomainEvent.CommentDeleted event) {
        var parent = event.issueId();
        var workspace = event.context().scopeId();
        if (workspace == null || !event.context().isGitHub() || parent == null) return;
        comments.mark(workspace, parent, List.of("issue:" + event.commentId()));
        copies.erase(workspace, parent, event.commentId(), false);
    }
}
