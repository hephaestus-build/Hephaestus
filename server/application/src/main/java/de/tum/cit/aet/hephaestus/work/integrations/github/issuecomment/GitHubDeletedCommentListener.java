package de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.DeletedComments;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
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

    @EventListener
    public void deleted(ScmDomainEvent.CommentDeleted event) {
        removed(event.context(), event.issueId(), false, event.providerCommentId());
    }

    @EventListener
    public void deleted(ScmDomainEvent.ReviewCommentDeleted event) {
        removed(event.context(), event.pullRequestId(), true, event.providerCommentId());
    }

    private void removed(EventContext context, @Nullable Long parent, boolean inline, @Nullable String ref) {
        var repository = context.repository();
        var provider = context.providerType();
        if (repository == null || parent == null || ref == null || ref.isBlank()) return;
        // Only a review comment webhook names the parent by its provider ID.
        if (provider == IdentityProviderType.GITHUB)
            comments.mark(repository.id(), provider, parent, inline, List.of(ref));
    }
}
