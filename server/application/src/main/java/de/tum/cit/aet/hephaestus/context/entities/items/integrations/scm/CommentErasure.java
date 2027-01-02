package de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemRows;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Comments have no workspace item of their own. A deletion names our row of the pull request, and the comment by the number of its tool. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class CommentErasure {
    private final ScmItemRows items;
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
     * @param workspace the workspace that observed the deletion
     * @param parent our row of the pull request that held the comment
     * @param comment the number that the provider gave the comment
     * @param inline whether the comment was on a line
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void erase(long workspace, long parent, long comment, boolean inline) {
        for (var item : items.commented(workspace, parent)) {
            events.publishEvent(new SourceErased(
                    workspace,
                    inline ? key(workspace, item.getId(), comment) : generalKey(workspace, item.getId(), comment)));
        }
    }
}
