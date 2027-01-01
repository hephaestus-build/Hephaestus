package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncedReviewCommand;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors.GitLabUserService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.BaseGitLabProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabItemIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWork;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookUser;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.events.GitLabPayloads;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.GitLabDeletedItem;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.GitLabDeletedItems;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores the notes of issues and merge requests, from a webhook and from a sync. The caller holds the lock on the row
 * of the issue or merge request, so one discussion gets one row.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class GitLabNoteProcessor extends BaseGitLabProcessor {
    private static final Logger log = LoggerFactory.getLogger(GitLabNoteProcessor.class);

    private static final Pattern DISCUSSION = Pattern.compile("gid://gitlab/Discussion/[0-9a-f]+");

    private final NoteRepository notes;
    private final DiscussionRepository discussions;
    private final GitLabDeletedItems deletedItems;
    private final ApplicationEventPublisher events;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public GitLabNoteProcessor(
            GitLabUserService gitLabUserService,
            ProviderUserRepository userRepository,
            NoteRepository notes,
            DiscussionRepository discussions,
            GitLabDeletedItems deletedItems,
            ApplicationEventPublisher events) {
        super(gitLabUserService, userRepository);
        this.notes = notes;
        this.discussions = discussions;
        this.deletedItems = deletedItems;
        this.events = events;
    }

    /**
     * A public note as GitLab gave it.
     *
     * @param authorId GitLab's id of the author, which decides whether the author was erased
     * @param discussionId GitLab's id of the discussion, or null where the note did not name it
     */
    public record NoteData(
            long nativeId,
            @Nullable String body,
            @Nullable String webUrl,
            @Nullable Long authorId,
            @Nullable Instant createdAt,
            @Nullable Instant updatedAt,
            @Nullable String discussionId,
            @Nullable NotePosition position) {}

    public enum Outcome {
        STORED,
        /** The author was erased: a new note has no row, and a stored one keeps no author and no words. */
        WITHHELD,
        /** GitLab deleted the note after it was read. */
        DELETED,
        /** The note belongs to another issue or merge request. */
        REFUSED;

        /** Whether nothing of the note is missing. */
        public boolean handled() {
            return this != REFUSED;
        }
    }

    /** @param note the row, also of a withheld note that is stored */
    public record Result(Outcome outcome, @Nullable Note note) {}

    /** Stores the note of a webhook. {@code actor} is who acted, which for an edit is the editor. */
    public Result storeDelivered(
            NoteData data, GitLabWork parent, @Nullable GitLabWebhookUser actor, ProcessingContext context) {
        ProviderUser author = isErased(data, parent) ? null : findAuthor(data.authorId(), actor, parent.getServerId());
        return store(data, parent, author, context.event(), CommentRead.UNCONFIRMED);
    }

    public Result storeRead(
            NoteData data, GitLabWork parent, @Nullable GitLabUserLookup from, EventContext context, CommentRead read) {
        ProviderUser author =
                from == null || isErased(data, parent) ? null : findOrCreateAuthor(from, parent.getServerId());
        return store(data, parent, author, context, read);
    }

    /** Whether a note with this id belongs to other work. A caller asks before it stores anything for the note. */
    public boolean belongsToAnother(long nativeId, long serverId, @Nullable GitLabWork parent) {
        return notes.findByServerIdAndNativeId(serverId, nativeId)
                .filter(note -> GitLabItemIdentity.refusesNote(nativeId, parent, note.getWork()))
                .isPresent();
    }

    public boolean isDeleted(Project project, long nativeId) {
        return deletedItems.contains(project.getId(), GitLabDeletedItem.Kind.NOTE, nativeId);
    }

    private boolean isErased(NoteData data, GitLabWork parent) {
        return erased(parent.getServerId(), data.authorId());
    }

    private Result store(
            NoteData data, GitLabWork parent, @Nullable ProviderUser author, EventContext context, CommentRead read) {
        if (isDeleted(parent.getProject(), data.nativeId())) return new Result(Outcome.DELETED, null);
        // The row lock comes first, so the check of the author sees an erasure that blanked the row before this write.
        // A later erasure waits for this write. The database blanks a new note of an erased person.
        Note stored = notes.lock(parent.getServerId(), data.nativeId()).orElse(null);
        if (stored != null && GitLabItemIdentity.refusesNote(data.nativeId(), parent, stored.getWork()))
            return new Result(Outcome.REFUSED, null);
        if (skipped(isErased(data, parent))) {
            if (stored != null) withhold(stored);
            return new Result(Outcome.WITHHELD, stored);
        }
        if (stored != null && stored.isAuthoredTextErased()) return new Result(Outcome.WITHHELD, stored);
        // An older webhook or page would restore older words (sync-lifecycle.mdx).
        if (stored != null
                && stored.getBody() != null
                && stored.getUpdatedAt() != null
                && data.updatedAt() != null
                && data.updatedAt().isBefore(stored.getUpdatedAt())) {
            log.debug("Skipped stale note: noteId={}", data.nativeId());
            return new Result(Outcome.STORED, stored);
        }

        boolean created = stored == null;
        Note note = stored == null ? newNote(data, parent) : stored;
        Set<String> changed = write(note, data, author);
        Note saved = notes.save(note);
        publish(saved, data, created, changed, context, read);
        return new Result(Outcome.STORED, saved);
    }

    private static Note newNote(NoteData data, GitLabWork parent) {
        var note = new Note();
        note.setNativeId(data.nativeId());
        note.setServerId(parent.getServerId());
        note.setWork(parent);
        // A note without an author and without words reads as erased.
        note.setBody("");
        return note;
    }

    private Set<String> write(Note note, NoteData data, @Nullable ProviderUser author) {
        Set<String> changed = new HashSet<>();
        String body = Objects.requireNonNullElse(sanitize(data.body()), "");
        // A row from before GitLab had its own tables can miss its words.
        if ((data.body() != null || note.getBody() == null) && !body.equals(note.getBody())) {
            note.setBody(body);
            changed.add("body");
        }
        if (data.webUrl() != null && !data.webUrl().equals(note.getWebUrl())) {
            note.setWebUrl(data.webUrl());
            changed.add("webUrl");
        }
        if (data.createdAt() != null) note.setCreatedAt(data.createdAt());
        if (data.updatedAt() != null && !data.updatedAt().equals(note.getUpdatedAt())) {
            note.setUpdatedAt(data.updatedAt());
            changed.add("updatedAt");
        }
        if (author != null && replacesAuthor(author, note.getAuthor())) {
            note.setAuthor(author);
            changed.add("author");
        }
        // GitLab moves the place with later pushes. The row keeps the place where the note was first stored.
        var position = data.position();
        if (position != null && !note.isOnChanges()) {
            note.setOldPath(position.oldPath());
            note.setNewPath(position.newPath());
            note.setOldLine(position.oldLine());
            note.setNewLine(position.newLine());
            note.setCommitSha(position.headSha());
            note.setStartOldLine(position.startOldLine());
            note.setStartNewLine(position.startNewLine());
        }
        if (data.discussionId() != null) link(note, data.discussionId());
        return changed;
    }

    /** Puts the note into its discussion. A discussion from before GitLab had its own tables can miss GitLab's id. */
    private void link(Note note, String nativeId) {
        Discussion held = note.getDiscussion();
        if (held != null && nativeId.equals(held.getNativeId())) return;
        Discussion named = discussions
                .find(note.getServerId(), note.getWork().getId(), nativeId)
                .orElse(null);
        if (named == null) {
            named = held != null && held.getNativeId() == null ? held : Discussion.on(note.getWork());
            named.setNativeId(nativeId);
            if (named.getCreatedAt() == null) {
                named.setCreatedAt(note.getCreatedAt());
                named.setUpdatedAt(note.getCreatedAt());
            }
            // Only a discussion on the changes has a state. A read of all discussions can say later that it is
            // resolved.
            if (named.getResolved() == null && note.isOnChanges()) named.setResolved(false);
            named = discussions.save(named);
        }
        note.setDiscussion(named);
    }

    private void publish(
            Note note, NoteData data, boolean created, Set<String> changed, EventContext context, CommentRead read) {
        GitLabWork parent = note.getWork();
        ProviderUser author = note.getAuthor();
        if (created) {
            events.publishEvent(
                    note.isOnChanges()
                            ? new ScmDomainEvent.ReviewCommentCreated(
                                    GitLabPayloads.lineComment(note), parent.getId(), context)
                            : new ScmDomainEvent.CommentCreated(GitLabPayloads.comment(note), parent.getId(), context));
            if (author != null && parent instanceof MergeRequest mergeRequest)
                recoverCommand(note, author, mergeRequest, data, context, read);
            return;
        }
        if (!note.isOnChanges() && !changed.isEmpty())
            events.publishEvent(
                    new ScmDomainEvent.CommentUpdated(GitLabPayloads.comment(note), parent.getId(), changed, context));
    }

    /** A sync that finds a new review command carries it out as the lost webhook would have. */
    private void recoverCommand(
            Note note,
            ProviderUser author,
            MergeRequest parent,
            NoteData data,
            EventContext context,
            CommentRead read) {
        if (context.scopeId() == null
                || author.getNativeId() == null
                || !read.canRecover(
                        data.nativeId(), data.body(), data.createdAt(), data.updatedAt(), parent.getHeadSha())) return;
        events.publishEvent(new SyncedReviewCommand(
                IntegrationKind.GITLAB,
                context.scopeId(),
                read.connectionId(),
                parent.getId(),
                parent.getServerId(),
                author.getNativeId(),
                note.getNativeId(),
                parent.getProject().getNativeId(),
                replyAddress(parent, data.discussionId()),
                data.createdAt()));
    }

    /** Where an answer to a note goes: the merge request and the discussion, or null when GitLab names no discussion. */
    static @Nullable String replyAddress(MergeRequest mergeRequest, @Nullable String discussionId) {
        return discussionId == null || !DISCUSSION.matcher(discussionId).matches()
                ? null
                : "gid://gitlab/MergeRequest/" + mergeRequest.getNativeId() + " " + discussionId;
    }

    /**
     * Leaves a stored note as the erasure of its author does. An earlier release stored some notes under the person who
     * edited them, where the erasure, which finds a person's notes by author, does not see them (#6206). The row keeps
     * its place in the discussion, so a reply to it stays a reply.
     */
    private void withhold(Note note) {
        if (notes.withhold(note.getId()) == 0) return;
        // The session must hold no words that a later flush could write.
        Objects.requireNonNull(entityManager).refresh(note);
        log.debug("Withheld note of an erased author: noteId={}", note.getId());
    }
}
