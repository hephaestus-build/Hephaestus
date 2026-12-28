package de.tum.cit.aet.hephaestus.work.scm.gitlab.issuecomment;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.AuthorAssociation;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.deleteditem.DeletedItemKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.deleteditem.DeletedItems;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.BaseGitLabProcessor;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabItemIdentity;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issuecomment.dto.GitLabNoteEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issuecomment.dto.GitLabNoteEventDTO.EmbeddedIssue;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issuecomment.dto.GitLabNoteEventDTO.EmbeddedMergeRequest;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issuecomment.dto.GitLabNoteEventDTO.NoteAttributes;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequestreviewcomment.GitLabDiffNoteWebhookProcessor;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.spi.ReviewCommand;
import de.tum.cit.aet.hephaestus.work.spi.SyncedReviewCommand;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Processes GitLab note webhooks and GraphQL sync data into {@link IssueComment} entities. */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabIssueCommentProcessor extends BaseGitLabProcessor {

    private static final Logger log = LoggerFactory.getLogger(GitLabIssueCommentProcessor.class);

    private final IssueCommentRepository commentRepository;
    private final GitLabDiffNoteWebhookProcessor diffNotes;
    private final IssueRepository issueRepository;
    private final PullRequestRepository pullRequestRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final EntityManager entityManager;

    private final Clock clock;
    private final GitLabItemIdentity identity;
    private final DeletedItems deletedItems;

    public GitLabIssueCommentProcessor(
            GitLabUserService gitLabUserService,
            IssueCommentRepository commentRepository,
            GitLabDiffNoteWebhookProcessor diffNotes,
            IssueRepository issueRepository,
            PullRequestRepository pullRequestRepository,
            UserRepository userRepository,
            LabelRepository labelRepository,
            ApplicationEventPublisher eventPublisher,
            EntityManager entityManager,
            Clock clock,
            GitLabItemIdentity identity,
            DeletedItems deletedItems) {
        super(gitLabUserService, userRepository, labelRepository);
        this.entityManager = entityManager;
        this.commentRepository = commentRepository;
        this.diffNotes = diffNotes;
        this.issueRepository = issueRepository;
        this.pullRequestRepository = pullRequestRepository;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
        this.identity = identity;
        this.deletedItems = deletedItems;
    }

    /**
     * Hold the typed row until the handler has finished every effect of the note. Only a public comment may
     * introduce a parent before its own webhook arrives. A note never restores a deleted parent.
     */
    @Nullable
    public Issue resolveParent(GitLabNoteEventDTO event, ProcessingContext context) {
        Repository repository = context.repository();
        Long providerId = context.providerId();
        if (repository == null
                || providerId == null
                || context.scopeId() == null
                || !Objects.equals(context.providerId(), repository.getProviderId())
                || EventContext.from(context).providerType() != IdentityProviderType.GITLAB
                || !event.namesParentIn(repository.getNativeId())) {
            log.warn("Skipped GitLab note: reason=unverifiedParent");
            return null;
        }
        long repositoryId = repository.getId();
        var mr = event.mergeRequest();
        var note = Objects.requireNonNull(event.objectAttributes());
        int number =
                mr != null ? mr.iid() : Objects.requireNonNull(event.issue()).iid();
        long nativeId = Objects.requireNonNull(note.noteableId());
        Issue parent;
        if (mr != null) {
            parent = pullRequestRepository
                    .findForUpdateByRepositoryIdAndNumber(repositoryId, number)
                    .orElse(null);
        } else {
            parent = issueRepository
                    .lockByRepositoryIdAndNumber(repositoryId, number)
                    .flatMap(issueRepository::findById)
                    .orElse(null);
        }
        if (parent != null) {
            var path =
                    mr != null ? GitLabItemIdentity.Path.MERGE_REQUEST_WEBHOOK : GitLabItemIdentity.Path.ISSUE_WEBHOOK;
            if (!Objects.equals(context.providerId(), parent.getProviderId())
                    || identity.refuses(path, repositoryId, number, parent.getNativeId(), nativeId)
                    || parent.getDeletedAt() != null) return null;
        }
        if (belongsToAnotherParent(event, parent, providerId)) return null;
        // Before a stub, a thread or a review is stored for the note, a diff note included.
        if (!event.isSystemNote()
                && !event.isInternalNote()
                && deletedItems.contains(repositoryId, DeletedItemKind.NOTE, note.id())) {
            log.debug("Skipped GitLab note: reason=deletedOnGitLab, noteId={}", note.id());
            return null;
        }
        if (parent == null) {
            if (event.isSystemNote() || event.isInternalNote() || skipsNoteOfErasedAuthor(note.authorId(), providerId))
                return null;
            if (deletedItems.contains(
                    repositoryId, mr != null ? DeletedItemKind.MERGE_REQUEST : DeletedItemKind.ISSUE, nativeId)) {
                log.debug("Skipped GitLab note: reason=parentDeletedOnGitLab, noteId={}", note.id());
                return null;
            }
            // Another address can already hold this native ID. A concurrent insert instead rolls the delivery
            // back for inbox retry, which checks the winning row from the start.
            if (issueRepository
                    .findHolding(providerId, nativeId, mr != null ? "PULL_REQUEST" : "ISSUE")
                    .isPresent()) {
                log.warn(
                        "Skipped GitLab note: reason=parentAtAnotherAddress, repositoryId={}, iid={}",
                        repositoryId,
                        number);
                return null;
            }
            return mr != null
                    ? createMinimalPullRequest(mr, event, context)
                    : createMinimalIssue(Objects.requireNonNull(event.issue()), event, context);
        }
        return parent;
    }

    /** The two tables share GitLab's note IDs. The writer locks and checks its own table before it writes. */
    private boolean belongsToAnotherParent(GitLabNoteEventDTO event, @Nullable Issue parent, long providerId) {
        long noteId = Objects.requireNonNull(event.objectAttributes()).id();
        boolean checkBoth = parent == null || event.isInternalNote() || event.isSystemNote();
        if (checkBoth || event.isDiffNote()) {
            var comment = commentRepository
                    .findByNativeIdAndProviderId(noteId, providerId)
                    .orElse(null);
            if (comment != null && GitLabItemIdentity.refusesNote(noteId, parent, comment.getIssue())) return true;
        }
        return (checkBoth || !event.isDiffNote())
                && diffNotes.belongsToAnotherParent(noteId, providerId, parent instanceof PullRequest pr ? pr : null);
    }

    /** Keep only the fact that the discussion contains a note that feedback readers might not see. */
    public void recordInternalNote(Issue parent, ProcessingContext context) {
        issueRepository.recordUnstoredNote(
                Objects.requireNonNull(context.scopeId()),
                Objects.requireNonNull(parent.getId()),
                Issue.UnstoredNotes.INTERNAL);
    }

    public record SyncNoteData(
            long id,
            @Nullable String body,
            @Nullable String url,
            @Nullable String authorGlobalId,
            @Nullable String authorUsername,
            @Nullable String authorName,
            @Nullable String authorAvatarUrl,
            @Nullable String authorWebUrl,
            @Nullable Boolean authorBot,
            @Nullable String createdAt,
            @Nullable String updatedAt) {}

    @Transactional
    @Nullable
    public IssueComment processFromSync(SyncNoteData data, Issue suppliedParent, Long providerId, Long scopeId) {
        return storeFromSync(data, suppliedParent, providerId, scopeId, null);
    }

    @Transactional
    @Nullable
    public IssueComment processFromSync(
            SyncNoteData data, Issue suppliedParent, Long providerId, Long scopeId, @Nullable String discussionId) {
        return storeFromSync(data, suppliedParent, providerId, scopeId, discussionId);
    }

    private @Nullable IssueComment storeFromSync(
            SyncNoteData data, Issue suppliedParent, Long providerId, Long scopeId, @Nullable String discussionId) {
        if (suppliedParent == null) {
            log.warn("Skipped sync note: reason=nullParent, noteId={}", data.id());
            return null;
        }

        // Sync returns a detached parent; event references must use this transaction's
        // relationships.
        Issue parent = issueRepository
                .findById(Objects.requireNonNull(suppliedParent.getId()))
                .orElseThrow(() -> new IllegalStateException("The comment's reviewed work no longer exists"));

        if (parent instanceof PullRequest) {
            pullRequestRepository.lockById(parent.getId());
        }

        // The author comes before the row lock, as on the webhook, so both paths take the locks in one order.
        User author = findOrCreateAuthor(authorOf(data), providerId);
        if (isDeleted(Objects.requireNonNull(parent.getRepository()).getId(), data.id())) return null;
        Optional<IssueComment> existingOpt =
                commentRepository.findForUpdateByNativeIdAndProviderId(data.id(), providerId);
        if (belongsToAnotherParent(existingOpt, parent, data.id())) return null;
        // Checked under the lock, as an erasure can commit after the caller's check. GitLab's author ID decides, also
        // when the author resolves to nobody.
        if (skipsNoteOfErasedAuthor(authorOf(data), providerId)) {
            existingOpt.ifPresent(comment -> withhold(comment, syncContext(parent, scopeId)));
            return null;
        }
        boolean isNew = existingOpt.isEmpty();
        IssueComment comment = existingOpt.orElseGet(IssueComment::new);
        Set<String> changedFields = new HashSet<>();

        if (isNew) {
            comment.setNativeId(data.id());
            comment.setProviderId(parent.getProviderId());
        }

        // A new note always has words, as diff notes do: a stored note with no author and no body reads as erased.
        String sanitizedBody = sanitize(data.body());
        if (sanitizedBody == null && isNew) sanitizedBody = "";
        if (sanitizedBody != null && !sanitizedBody.equals(comment.getBody())) {
            changedFields.add("body");
            comment.setBody(sanitizedBody);
        }

        if (data.url() != null && !data.url().equals(comment.getHtmlUrl())) {
            changedFields.add("htmlUrl");
            comment.setHtmlUrl(data.url());
        }

        if (isNew) {
            comment.setAuthorAssociation(AuthorAssociation.NONE);
        }
        comment.setIssue(parent);

        if (data.createdAt() != null) {
            comment.setCreatedAt(parseGitLabTimestamp(data.createdAt()));
        }
        // GitLab's Note.updated_at must be persisted VERBATIM. Never fall back to
        // createdAt when updatedAt is absent — that erases the edit history. If GitLab
        // returns a distinct value from what we stored previously, track the field so a
        // CommentUpdated event fires downstream (inline-feedback / profile views rely on
        // updatedAt divergence to detect edits).
        if (data.updatedAt() != null) {
            Instant newUpdatedAt = parseGitLabTimestamp(data.updatedAt());
            if (newUpdatedAt != null && !newUpdatedAt.equals(comment.getUpdatedAt())) {
                comment.setUpdatedAt(newUpdatedAt);
                if (!isNew) {
                    changedFields.add("updatedAt");
                }
            }
        }

        if (author != null && replacesAuthor(author, comment.getAuthor())) {
            comment.setAuthor(author);
            changedFields.add("author");
        }

        IssueComment saved = commentRepository.save(comment);
        Long issueId = parent.getId();
        if (!isNew && changedFields.contains("author")) {
            eventPublisher.publishEvent(new ScmDomainEvent.CommentAuthorCorrected(
                    saved.getId(), Objects.requireNonNull(author).getId(), syncContext(parent, scopeId)));
        }

        if (isNew) {
            EventContext eventCtx = syncContext(parent, scopeId);
            eventPublisher.publishEvent(
                    new ScmDomainEvent.CommentCreated(ScmEventPayload.CommentData.from(saved), issueId, eventCtx));
            var createdAt = parseGitLabTimestamp(data.createdAt());
            Long authorId = author == null ? null : ReviewCommand.namedHuman(author.getNativeId(), author.botAccount());
            if (parent instanceof PullRequest
                    && authorId != null
                    && ReviewCommand.matchesNewlySynced(
                            data.body(), createdAt, parseGitLabTimestamp(data.updatedAt()))) {
                eventPublisher.publishEvent(new SyncedReviewCommand(
                        IntegrationKind.GITLAB,
                        scopeId,
                        issueId,
                        providerId,
                        authorId,
                        data.id(),
                        parent.requireRepository().getNameWithOwner(),
                        parent.getNumber(),
                        parent.getNativeId(),
                        discussionId,
                        createdAt));
            }
            log.debug("Created comment from sync: commentId={}, parentId={}", saved.getId(), issueId);
        } else if (!changedFields.isEmpty()) {
            EventContext eventCtx = syncContext(parent, scopeId);
            eventPublisher.publishEvent(new ScmDomainEvent.CommentUpdated(
                    ScmEventPayload.CommentData.from(saved), issueId, changedFields, eventCtx));
            log.debug("Updated comment from sync: commentId={}, changed={}", saved.getId(), changedFields);
        }

        return saved;
    }

    /**
     * Whether GitLab names an erased person as the note's author. A sync counts a note that {@link #processFromSync}
     * withheld for this as handled, never as missing.
     */
    public boolean isErasedAuthor(SyncNoteData data, Long providerId) {
        return isErased(authorOf(data), providerId);
    }

    /**
     * Whether GitLab deleted the note. A sync counts such a note as handled, never as missing: it read the note before
     * the deletion.
     */
    public boolean isDeleted(long repositoryId, long noteId) {
        return deletedItems.contains(repositoryId, DeletedItemKind.NOTE, noteId);
    }

    /**
     * Withholds a note that GitLab names an erased person as the author of. A new one is stored nowhere. A stored one
     * keeps no author and no words, as their erasure leaves a note: an earlier release stored some notes under the
     * person who edited them, where the erasure, which finds a person's notes by author, does not see them (#6206).
     */
    private void withholdErasedNote(long nativeId, Long providerId, Issue parent, EventContext context) {
        commentRepository
                .findForUpdateByNativeIdAndProviderId(nativeId, providerId)
                .filter(comment -> !belongsToAnotherParent(Optional.of(comment), parent, nativeId))
                .ifPresent(comment -> withhold(comment, context));
    }

    /** Withholds the locked note, then reloads it, so the session holds no words that a later flush could write. */
    private void withhold(IssueComment comment, EventContext context) {
        long commentId = Objects.requireNonNull(comment.getId());
        if (commentRepository.withhold(commentId) == 0) return;
        entityManager.refresh(comment);
        eventPublisher.publishEvent(new ScmDomainEvent.CommentAuthorCorrected(commentId, null, context));
        log.debug("Withheld note of an erased author: commentId={}", commentId);
    }

    /** Note ids are instance-wide: a stored note cannot move to another issue or merge request, nor be changed by one. */
    private static boolean belongsToAnotherParent(Optional<IssueComment> stored, Issue parent, long noteId) {
        return stored.filter(comment -> GitLabItemIdentity.refusesNote(noteId, parent, comment.getIssue()))
                .isPresent();
    }

    private EventContext syncContext(Issue parent, Long scopeId) {
        return EventContext.forSync(
                scopeId,
                Objects.requireNonNull(RepositoryRef.from(parent.getRepository())),
                IdentityProviderType.GITLAB,
                clock.instant());
    }

    private static GitLabUserLookup authorOf(SyncNoteData data) {
        return GitLabUserLookup.of(
                data.authorGlobalId(),
                data.authorUsername(),
                data.authorName(),
                data.authorAvatarUrl(),
                data.authorWebUrl(),
                data.authorBot());
    }

    @Nullable
    public IssueComment processNote(GitLabNoteEventDTO event, Issue parent, ProcessingContext context) {
        var attrs = Objects.requireNonNull(event.objectAttributes());
        long providerId = Objects.requireNonNull(context.providerId());
        if (skipsNoteOfErasedAuthor(attrs.authorId(), providerId)) {
            withholdErasedNote(attrs.id(), providerId, parent, EventContext.from(context));
            return null;
        }
        User author = findAuthor(attrs.authorId(), event.user(), providerId);
        return processCommentInternal(attrs, parent, author, context);
    }

    private @Nullable IssueComment processCommentInternal(
            NoteAttributes attrs, Issue parent, @Nullable User author, ProcessingContext context) {
        Long issueId = parent.getId();
        // The row lock comes first, so the check below sees an erasure that blanked the row before this write. A later
        // erasure waits for this write and blanks the row if it still names the person. A new note, or one stored under
        // another author, is covered by the item text trigger and the restricted-identity sweep (#6208).
        Optional<IssueComment> existingOpt = commentRepository.findForUpdateByNativeIdAndProviderId(
                attrs.id(), Objects.requireNonNull(context.providerId()));
        if (belongsToAnotherParent(existingOpt, parent, attrs.id())) return null;
        // Checked again under the lock, as an erasure can commit after the first check. GitLab's author ID decides,
        // also when the author resolves to nobody.
        if (skipsNoteOfErasedAuthor(attrs.authorId(), context.providerId())) {
            existingOpt.ifPresent(comment -> withhold(comment, EventContext.from(context)));
            return null;
        }
        boolean isNew = existingOpt.isEmpty();
        // An older webhook would restore older words (sync-lifecycle.mdx).
        Instant eventUpdatedAt = attrs.updatedAt() == null ? null : parseGitLabTimestamp(attrs.updatedAt());
        if (!isNew
                && eventUpdatedAt != null
                && existingOpt.get().getUpdatedAt() != null
                && eventUpdatedAt.isBefore(existingOpt.get().getUpdatedAt())) {
            log.debug("Skipped stale note: noteId={}", attrs.id());
            return existingOpt.get();
        }
        IssueComment comment = existingOpt.orElseGet(IssueComment::new);
        Set<String> changedFields = new HashSet<>();

        if (isNew) {
            comment.setNativeId(attrs.id());
            comment.setProviderId(Objects.requireNonNull(context.providerId()));
        }

        // A new note always has words, as diff notes do: a stored note with no author and no body reads as erased.
        String sanitizedBody = sanitize(attrs.note());
        if (sanitizedBody == null && isNew) sanitizedBody = "";
        if (sanitizedBody != null && !sanitizedBody.equals(comment.getBody())) {
            changedFields.add("body");
            comment.setBody(sanitizedBody);
        }

        if (attrs.url() != null && !attrs.url().equals(comment.getHtmlUrl())) {
            changedFields.add("htmlUrl");
            comment.setHtmlUrl(attrs.url());
        }

        if (isNew) {
            comment.setAuthorAssociation(AuthorAssociation.NONE);
        }
        comment.setIssue(parent);

        if (attrs.createdAt() != null) {
            comment.setCreatedAt(parseGitLabTimestamp(attrs.createdAt()));
        }
        if (attrs.updatedAt() != null) {
            comment.setUpdatedAt(parseGitLabTimestamp(attrs.updatedAt()));
        }

        if (author != null && replacesAuthor(author, comment.getAuthor())) {
            comment.setAuthor(author);
            changedFields.add("author");
        }

        IssueComment saved = commentRepository.save(comment);
        if (!isNew && changedFields.contains("author")) {
            eventPublisher.publishEvent(new ScmDomainEvent.CommentAuthorCorrected(
                    saved.getId(), Objects.requireNonNull(author).getId(), EventContext.from(context)));
        }

        if (isNew) {
            eventPublisher.publishEvent(new ScmDomainEvent.CommentCreated(
                    ScmEventPayload.CommentData.from(saved), issueId, EventContext.from(context)));
            log.debug("Created comment: commentId={}, parentId={}", saved.getId(), issueId);
        } else if (!changedFields.isEmpty()) {
            eventPublisher.publishEvent(new ScmDomainEvent.CommentUpdated(
                    ScmEventPayload.CommentData.from(saved), issueId, changedFields, EventContext.from(context)));
            log.debug("Updated comment: commentId={}, changedFields={}", saved.getId(), changedFields);
        }

        return saved;
    }

    private Issue createMinimalIssue(EmbeddedIssue dto, GitLabNoteEventDTO event, ProcessingContext context) {
        Repository repository = Objects.requireNonNull(context.repository());
        Issue issue = new Issue();
        issue.setNativeId(dto.id());
        issue.setProviderId(repository.getProviderId());
        issue.setNumber(dto.iid());
        issue.setTitle(Objects.requireNonNullElse(sanitize(dto.title()), ""));
        issue.setBody(sanitize(dto.description()));
        issue.setState(convertIssueState(dto.state()));
        issue.setHtmlUrl(dto.url());
        issue.setAuthor(findAuthor(dto.authorId(), event.user(), Objects.requireNonNull(context.providerId())));
        issue.setCreatedAt(parseGitLabTimestamp(dto.createdAt()));
        issue.setUpdatedAt(parseGitLabTimestamp(dto.updatedAt()));
        issue.setRepository(repository);
        issue.setLastSyncAt(Instant.now());

        Issue saved = issueRepository.save(issue);
        log.info(
                "Created stub Issue from note webhook: issueId={}, iid={}, repo={}",
                saved.getId(),
                saved.getNumber(),
                repository.getNameWithOwner());
        return saved;
    }

    private PullRequest createMinimalPullRequest(
            EmbeddedMergeRequest dto, GitLabNoteEventDTO event, ProcessingContext context) {
        Repository repository = Objects.requireNonNull(context.repository());
        PullRequest pr = new PullRequest();
        pr.setNativeId(dto.id());
        pr.setProviderId(repository.getProviderId());
        pr.setNumber(dto.iid());
        pr.setTitle(Objects.requireNonNullElse(sanitize(dto.title()), ""));
        pr.setBody(sanitize(dto.description()));
        Issue.State mappedState = convertMrState(dto.state());
        pr.setState(mappedState);
        pr.setHtmlUrl(dto.url());
        pr.setAuthor(findAuthor(dto.authorId(), event.user(), Objects.requireNonNull(context.providerId())));
        pr.setDraft(dto.draft());
        pr.setMerged(mappedState == Issue.State.MERGED);
        // A note carries no counts of its merge request: PullRequest#countsKnown stays false until a sync reads them.
        pr.setHeadRefName(dto.sourceBranch());
        pr.setBaseRefName(dto.targetBranch());
        pr.setCreatedAt(parseGitLabTimestamp(dto.createdAt()));
        // The note can be newer than the opening, but it carries no head to version the open work.
        if (mappedState != Issue.State.OPEN) pr.setUpdatedAt(parseGitLabTimestamp(dto.updatedAt()));
        pr.setRepository(repository);
        pr.setLastSyncAt(Instant.now());

        PullRequest saved = pullRequestRepository.save(pr);
        log.info(
                "Created stub PullRequest from note webhook: prId={}, iid={}, repo={}",
                saved.getId(),
                saved.getNumber(),
                repository.getNameWithOwner());
        return saved;
    }

    private Issue.State convertIssueState(@Nullable String state) {
        if (state == null) return Issue.State.OPEN;
        return switch (state.toLowerCase(Locale.ROOT)) {
            case "opened" -> Issue.State.OPEN;
            case "closed" -> Issue.State.CLOSED;
            default -> Issue.State.OPEN;
        };
    }

    private Issue.State convertMrState(@Nullable String state) {
        if (state == null) return Issue.State.OPEN;
        return switch (state.toLowerCase(Locale.ROOT)) {
            case "opened" -> Issue.State.OPEN;
            case "closed" -> Issue.State.CLOSED;
            case "merged" -> Issue.State.MERGED;
            default -> Issue.State.OPEN;
        };
    }
}
