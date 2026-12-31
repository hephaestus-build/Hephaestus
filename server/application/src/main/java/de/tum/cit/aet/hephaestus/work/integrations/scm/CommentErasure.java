package de.tum.cit.aet.hephaestus.work.integrations.scm;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.work.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceQuery;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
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

    /** A provider can number comments on the pull request and comments on a line apart from each other. */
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

    /**
     * @param parent the pull request that held the comment
     * @param nativeParent whether {@code parent} is the number of the provider, not of our row
     * @param comment the number that the provider gave the comment
     * @param inline whether the comment was on a line
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void erase(EventContext context, long parent, boolean nativeParent, long comment, boolean inline) {
        var repository = context.repository();
        var provider = context.providerType();
        if (repository == null || provider == null) return;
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
