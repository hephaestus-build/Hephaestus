package de.tum.cit.aet.hephaestus.work.scm.gitlab.sync;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.DeletedComments;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class GitLabDeletedCommentListener {
    private final DeletedComments comments;

    @EventListener
    public void deleted(ScmDomainEvent.CommentDeleted event) {
        removed(event.context(), event.issueId(), event.providerCommentId());
    }

    @EventListener
    public void deleted(ScmDomainEvent.ReviewCommentDeleted event) {
        removed(event.context(), event.pullRequestId(), event.providerCommentId());
    }

    private void removed(EventContext context, @Nullable Long parent, @Nullable String ref) {
        var repository = context.repository();
        var provider = context.providerType();
        if (repository == null || parent == null || ref == null || ref.isBlank()) return;
        if (provider != IdentityProviderType.GITLAB) return;
        var batch = TransactionSynchronizationManager.getSynchronizations().stream()
                .filter(DeletedNotes.class::isInstance)
                .map(DeletedNotes.class::cast)
                .filter(notes -> notes.repository == repository.id() && notes.parent == parent)
                .findFirst()
                .orElseGet(() -> {
                    var notes = new DeletedNotes(repository.id(), parent);
                    TransactionSynchronizationManager.registerSynchronization(notes);
                    return notes;
                });
        batch.refs.add(ref);
        batch.refs.add("gid://gitlab/Note/" + ref);
        batch.refs.add("gid://gitlab/DiffNote/" + ref);
        batch.refs.add("gid://gitlab/DiscussionNote/" + ref);
    }

    // One GitLab transaction reconciles one parent. Lock all its feedback before any of its placements.
    @RequiredArgsConstructor
    private final class DeletedNotes implements TransactionSynchronization {
        private final long repository;
        private final long parent;
        private final List<String> refs = new ArrayList<>();

        @Override
        public void beforeCommit(boolean readOnly) {
            comments.mark(repository, IdentityProviderType.GITLAB, parent, false, refs);
        }
    }
}
