package de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.DeletedComments;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class GitHubDeletedCommentListener {
    private final DeletedComments comments;
    private final PullRequestRepository pullRequests;

    @EventListener
    public void deleted(ScmDomainEvent.CommentDeleted event) {
        if (event.context().isGitHub() && event.issueId() != null) removed(event.issueId(), event.providerCommentId());
    }

    /** This event names the pull request by the id that GitHub gave it. */
    @EventListener
    public void deleted(ScmDomainEvent.ReviewCommentDeleted event) {
        var repository = event.context().repository();
        if (event.context().isGitHub() && repository != null)
            pullRequests
                    .findIdByNativeId(repository.id(), event.pullRequestId())
                    .ifPresent(parent -> removed(parent, event.providerCommentId()));
    }

    private void removed(long parent, @Nullable String ref) {
        if (ref != null && !ref.isBlank()) comments.mark(parent, List.of(ref));
    }
}
