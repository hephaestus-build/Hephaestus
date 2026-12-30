package de.tum.cit.aet.hephaestus.work.integrations.scm;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.work.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceQuery;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Comments have no workspace item of their own. A deletion names the native pull request and comment. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class CommentErasure {
    private final ScmItemSourceQuery items;
    private final ApplicationEventPublisher events;

    public static String key(long workspace, long item, long comment) {
        return key(workspace, item, "review-comment", comment);
    }

    /** GitHub numbers comments on the pull request and comments on a line apart from each other. */
    public static String generalKey(long workspace, long item, long comment) {
        return key(workspace, item, "issue-comment", comment);
    }

    private static String key(long workspace, long item, String kind, long comment) {
        return new CanonicalDigest()
                .add(SourceDependencies.item(workspace, item))
                .add(kind)
                .add(Long.toString(comment))
                .hex();
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleted(ScmDomainEvent.ReviewCommentDeleted event) {
        // GitHub's event names both rows by the provider's number, GitLab's by ours.
        boolean github = event.context().isGitHub();
        erase(event.context(), event.pullRequestId(), github, event.commentId(), event.providerCommentId(), true);
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleted(ScmDomainEvent.CommentDeleted event) {
        erase(event.context(), event.issueId(), false, event.commentId(), event.providerCommentId(), false);
    }

    private void erase(
            EventContext context,
            @Nullable Long parent,
            boolean nativeParent,
            long comment,
            @Nullable String provided,
            boolean inline) {
        var repository = context.repository();
        var provider = context.providerType();
        if (repository == null || parent == null || provider == null) return;
        if (provider == IdentityProviderType.GITLAB) {
            if (provided == null || !provided.matches("[0-9]{1,18}")) return;
            comment = Long.parseLong(provided);
        }
        for (var item : items.commentItems(repository.id(), provider.name(), parent, nativeParent)) {
            long workspace = item.getWorkspaceId();
            events.publishEvent(new SourceErased(
                    workspace,
                    inline
                            ? key(workspace, item.getItemId(), comment)
                            : generalKey(workspace, item.getItemId(), comment)));
        }
    }
}
