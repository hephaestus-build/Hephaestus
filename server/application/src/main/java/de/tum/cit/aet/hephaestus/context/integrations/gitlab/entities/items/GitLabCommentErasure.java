package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.CommentErasure;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A deleted note names itself by our row, so the number of GitLab comes beside it. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitLabCommentErasure {
    private final CommentErasure copies;

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleted(ScmDomainEvent.ReviewCommentDeleted event) {
        erase(event.context(), event.pullRequestId(), event.providerCommentId(), true);
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleted(ScmDomainEvent.CommentDeleted event) {
        erase(event.context(), event.issueId(), event.providerCommentId(), false);
    }

    private void erase(EventContext context, @Nullable Long parent, @Nullable String note, boolean inline) {
        if (!context.isGitLab() || parent == null || note == null || !note.matches("[0-9]{1,18}")) return;
        var workspace = context.scopeId();
        if (workspace == null) return;
        copies.erase(workspace, parent, Long.parseLong(note), inline);
    }
}
