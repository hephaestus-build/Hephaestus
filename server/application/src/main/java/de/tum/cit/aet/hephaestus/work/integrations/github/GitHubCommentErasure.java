package de.tum.cit.aet.hephaestus.work.integrations.github;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.integrations.scm.CommentErasure;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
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
    private final PullRequestRepository pullRequests;

    /** This event names the pull request by the number of GitHub too. */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleted(ScmDomainEvent.ReviewCommentDeleted event) {
        var repository = event.context().repository();
        if (event.context().isGitHub() && repository != null)
            pullRequests
                    .findIdByNativeId(repository.id(), event.pullRequestId())
                    .ifPresent(parent -> copies.erase(parent, event.commentId(), true));
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleted(ScmDomainEvent.CommentDeleted event) {
        var parent = event.issueId();
        if (event.context().isGitHub() && parent != null) copies.erase(parent, event.commentId(), false);
    }
}
