package de.tum.cit.aet.hephaestus.work.integrations.github;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.scm.CommentErasure;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.DeletedComments;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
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
        if (!event.context().isGitHub()) return;
        comments.mark(event.pullRequestId(), List.of("review:" + event.commentId()));
        copies.erase(event.pullRequestId(), event.commentId(), true);
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleted(ScmDomainEvent.CommentDeleted event) {
        var parent = event.issueId();
        if (!event.context().isGitHub() || parent == null) return;
        comments.mark(parent, List.of("issue:" + event.commentId()));
        copies.erase(parent, event.commentId(), false);
    }
}
