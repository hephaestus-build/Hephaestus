package de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion;

import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.GitLabReviewDecisions;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ReviewThreadChangedEvent;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Stores what a read of GitLab says about discussions. Each write locks the issue or merge request first. */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class GitLabDiscussionWriter {
    private static final Logger log = LoggerFactory.getLogger(GitLabDiscussionWriter.class);

    private final MergeRequestRepository mergeRequests;
    private final GitLabIssueRepository issues;
    private final DiscussionRepository discussions;
    private final NoteRepository storedNotes;
    private final GitLabNoteProcessor notes;
    private final GitLabReviewDecisions decisions;
    private final ItemIndexService items;
    private final ApplicationEventPublisher events;

    /** @param missed the notes that should be stored and are not. A note withheld or deleted on GitLab is not missed. */
    record Stored(int notes, int missed) {}

    /** Stores the notes of one discussion. Its resolution waits for the whole read ({@link #recordResolutions}). */
    Stored store(
            ReadDiscussion discussion,
            long mergeRequestId,
            long workspaceId,
            long connectionId,
            @Nullable String head) {
        MergeRequest mergeRequest = mergeRequests.lockById(mergeRequestId).orElse(null);
        if (mergeRequest == null) return new Stored(0, 1);
        var context = ProcessingContext.forSync(workspaceId, mergeRequest.getProject())
                .event();
        NotePosition position = discussion.position();
        int stored = 0;
        int missed = 0;
        // A stored note of an erased person stays the start and names nobody, so a reply to it reports no review.
        // A note that is stored nowhere starts nothing, as on the webhook.
        boolean started = false;
        for (ReadNote note : discussion.notes()) {
            if (note.internal()) continue;
            if (note.system()) {
                recordDecision(note, mergeRequest);
                continue;
            }
            if (note.nativeId() == null) {
                missed++;
                continue;
            }
            var result = notes.storeRead(
                    note.data(note.nativeId(), discussion.nativeId(), position),
                    mergeRequest,
                    note.author(),
                    !started,
                    context,
                    note.read(head, connectionId));
            if (!result.outcome().handled()) missed++;
            else if (result.outcome() == GitLabNoteProcessor.Outcome.STORED) stored++;
            started |= result.note() != null || !result.outcome().handled();
        }
        return new Stored(stored, missed);
    }

    /** Stores a page of an issue's notes. */
    Stored store(List<ReadNote> page, long issueId, long workspaceId) {
        GitLabIssue issue = issues.lockById(issueId).orElse(null);
        if (issue == null) return new Stored(0, page.size());
        var context = ProcessingContext.forSync(workspaceId, issue.getProject()).event();
        int stored = 0;
        int missed = 0;
        for (ReadNote note : page) {
            if (note.internal()) continue;
            if (note.system() || note.position() != null || note.nativeId() == null) {
                missed++;
                continue;
            }
            var result = notes.storeRead(
                    note.data(note.nativeId(), null, null),
                    issue,
                    note.author(),
                    false,
                    context,
                    CommentRead.UNCONFIRMED);
            if (!result.outcome().handled()) missed++;
            else if (result.outcome() == GitLabNoteProcessor.Outcome.STORED) stored++;
        }
        return new Stored(stored, missed);
    }

    /** A system note is no comment, but three of them are the only place that says who decided on a review and when. */
    private void recordDecision(ReadNote note, MergeRequest mergeRequest) {
        if (note.body() == null || note.createdAt() == null || !GitLabReviewDecisions.isDecision(note.body())) return;
        var from = note.author();
        if (from == null || notes.isErased(from, mergeRequest.getProviderId())) return;
        User author = notes.findOrCreateAuthor(from, mergeRequest.getProviderId());
        if (author != null) decisions.record(mergeRequest, author, note.body(), note.createdAt(), false);
    }

    /**
     * Records the resolution of each discussion on the changes, from a read that reached the last page. A read that
     * began before the recorded one changes nothing. An accepted read is recorded also where it changes nothing, so an
     * older one that arrives later cannot undo it.
     *
     * @return whether the read was recorded
     */
    boolean recordResolutions(Project project, int iid, long nativeId, Instant requestedAt, List<ReadDiscussion> read) {
        MergeRequest mergeRequest = mergeRequests.lock(project.getId(), iid).orElse(null);
        if (mergeRequest == null || mergeRequest.getNativeId() != nativeId) return false;
        Instant recorded = mergeRequest.getDiscussionsObservedAt();
        if (recorded != null && !requestedAt.isAfter(recorded)) {
            log.debug("Skipped discussion read: reason=notNewer, mergeRequestId={}", mergeRequest.getId());
            return false;
        }
        mergeRequest.setDiscussionsObservedAt(requestedAt);
        boolean changed = false;
        for (ReadDiscussion discussion : read) {
            if (discussion.position() == null || hasNoStorableComment(discussion, mergeRequest)) continue;
            changed |= recordResolution(discussion, mergeRequest, requestedAt);
        }
        if (changed) items.refresh(mergeRequest.itemKind(), List.of(mergeRequest.getId()));
        return true;
    }

    private boolean recordResolution(ReadDiscussion read, MergeRequest mergeRequest, Instant requestedAt) {
        Discussion discussion = findOrCreate(read, mergeRequest);
        if (read.resolved() == null) return false;
        boolean resolved = read.resolved();
        boolean before = Boolean.TRUE.equals(discussion.getResolved());
        boolean changed = before != resolved;
        String actor = null;
        if (resolved) {
            var from = read.resolvedBy();
            // An erased person is linked to nothing again (#6188).
            User resolver = from == null || notes.isErased(from, mergeRequest.getProviderId())
                    ? null
                    : notes.findOrCreateUser(from, mergeRequest.getProviderId());
            boolean again = read.resolvedAt() != null && !read.resolvedAt().equals(discussion.getResolvedAt());
            // The stored person did not resolve it this time, also where the read names nobody.
            if (again) discussion.setResolvedAt(read.resolvedAt());
            if (resolver != null || again) discussion.setResolvedBy(resolver);
            changed |= again;
            if (resolver != null) actor = String.valueOf(resolver.getNativeId());
        } else {
            discussion.setResolvedBy(null);
            discussion.setResolvedAt(null);
        }
        discussion.setResolved(resolved);
        if (changed)
            discussion.setResolutionChangedAt(resolved && read.resolvedAt() != null ? read.resolvedAt() : requestedAt);
        if (before != resolved) {
            for (var item : discussions.findItems(mergeRequest.getId()))
                events.publishEvent(new ReviewThreadChangedEvent(
                        item.getWorkspaceId(), item.getItemId(), read.nativeId(), resolved, actor));
        }
        return changed;
    }

    /** A discussion from before GitLab had its own tables can miss GitLab's id. Its notes name it. */
    private Discussion findOrCreate(ReadDiscussion read, MergeRequest mergeRequest) {
        return discussions
                .find(mergeRequest.getId(), read.nativeId())
                .or(() -> unnamed(read, mergeRequest))
                .orElseGet(() -> {
                    var discussion = new Discussion(mergeRequest);
                    discussion.setNativeId(read.nativeId());
                    discussion.setResolved(false);
                    discussion.setCreatedAt(read.notes().getFirst().createdAt());
                    discussion.setUpdatedAt(discussion.getCreatedAt());
                    return discussions.save(discussion);
                });
    }

    private Optional<Discussion> unnamed(ReadDiscussion read, MergeRequest mergeRequest) {
        return read.notes().stream()
                .map(ReadNote::nativeId)
                .filter(Objects::nonNull)
                .findFirst()
                .flatMap(id -> storedNotes.findByProviderIdAndNativeId(mergeRequest.getProviderId(), id))
                .map(Note::getDiscussion)
                .filter(held -> held.getNativeId() == null)
                .map(held -> {
                    held.setNativeId(read.nativeId());
                    return held;
                });
    }

    /** Whether an erased person wrote each comment (#6206) or GitLab deleted it: such a discussion gets no row. */
    private boolean hasNoStorableComment(ReadDiscussion read, MergeRequest mergeRequest) {
        var comments = read.notes().stream().filter(ReadNote::isComment).toList();
        return !comments.isEmpty()
                && comments.stream()
                        .allMatch(note -> notes.erased(mergeRequest.getProviderId(), note.authorId())
                                || (note.nativeId() != null
                                        && notes.isDeleted(mergeRequest.getProject(), note.nativeId())));
    }
}
