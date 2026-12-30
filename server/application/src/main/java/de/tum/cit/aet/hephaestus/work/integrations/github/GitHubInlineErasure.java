package de.tum.cit.aet.hephaestus.work.integrations.github;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.work.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceQuery;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Inline comments have no workspace item of their own. A deletion names the native pull request and comment. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubInlineErasure {
    private final ScmItemSourceQuery items;
    private final ApplicationEventPublisher events;

    static String key(long workspace, long item, long comment) {
        return new CanonicalDigest()
                .add(SourceDependencies.item(workspace, item))
                .add("github.review-comment")
                .add(Long.toString(comment))
                .hex();
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleted(ScmDomainEvent.ReviewCommentDeleted event) {
        var repository = event.context().repository();
        if (!event.context().isGitHub() || repository == null) return;
        for (var item :
                items.commentItems(repository.id(), IdentityProviderType.GITHUB.name(), event.pullRequestId(), true)) {
            long workspace = item.getWorkspaceId();
            events.publishEvent(new SourceErased(workspace, key(workspace, item.getItemId(), event.commentId())));
        }
    }
}
