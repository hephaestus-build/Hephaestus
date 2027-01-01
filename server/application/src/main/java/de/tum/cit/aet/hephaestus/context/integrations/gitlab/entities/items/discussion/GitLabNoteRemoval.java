package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWork;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.GitLabDeletedItem;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.GitLabDeletedItems;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Removes the notes that GitLab deleted. The caller proved for each note that GitLab no longer has it. */
@Component
@RequiredArgsConstructor
public class GitLabNoteRemoval {
    private final GitLabIssueRepository issues;
    private final MergeRequestRepository mergeRequests;
    private final NoteRepository notes;
    private final DiscussionRepository discussions;
    private final GitLabDeletedItems deletedItems;
    private final ApplicationEventPublisher events;

    /**
     * @param discussions the discussions that were there before the proof began. One of them that has no note left goes.
     * @return how many notes went
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int remove(
            GitLabWork parent,
            List<NoteRepository.Listed> stale,
            List<Long> discussions,
            long workspaceId,
            Instant at) {
        // The writers of a note hold this row, so none of them stores a note between the steps.
        GitLabWork held = parent instanceof MergeRequest
                ? mergeRequests.lockById(parent.getId()).orElse(null)
                : issues.lockById(parent.getId()).orElse(null);
        if (held == null) return 0;
        var project = held.getProject();
        deletedItems.add(
                project.getId(),
                GitLabDeletedItem.Kind.NOTE,
                stale.stream().map(NoteRepository.Listed::getNativeId).toList());
        int count = stale.isEmpty()
                ? 0
                : notes.deleteListed(
                        parent.getId(),
                        stale.stream().map(NoteRepository.Listed::getId).toList());
        if (!discussions.isEmpty()) this.discussions.deleteEmpty(discussions);
        if (count > 0) {
            var context = EventContext.forSync(workspaceId, project.ref(), IdentityProviderType.GITLAB, at);
            for (var note : stale) {
                String nativeId = Long.toString(note.getNativeId());
                events.publishEvent(
                        note.isOnChanges()
                                ? new ScmDomainEvent.ReviewCommentDeleted(
                                        note.getId(), parent.getId(), nativeId, context)
                                : new ScmDomainEvent.CommentDeleted(note.getId(), parent.getId(), nativeId, context));
            }
        }
        return count;
    }
}
