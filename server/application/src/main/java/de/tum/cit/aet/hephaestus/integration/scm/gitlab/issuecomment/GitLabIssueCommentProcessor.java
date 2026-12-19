package de.tum.cit.aet.hephaestus.integration.scm.gitlab.issuecomment;

import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.scm.domain.common.AuthorAssociation;
import de.tum.cit.aet.hephaestus.integration.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.integration.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.integration.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.integration.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.integration.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.BaseGitLabProcessor;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabProperties;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.issuecomment.dto.GitLabNoteEventDTO;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.issuecomment.dto.GitLabNoteEventDTO.EmbeddedIssue;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.issuecomment.dto.GitLabNoteEventDTO.EmbeddedMergeRequest;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.issuecomment.dto.GitLabNoteEventDTO.NoteAttributes;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.user.GitLabUserService;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Processes GitLab note webhooks and GraphQL sync data into {@link IssueComment} entities. */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabIssueCommentProcessor extends BaseGitLabProcessor {

    private static final Logger log = LoggerFactory.getLogger(GitLabIssueCommentProcessor.class);

    private final IssueCommentRepository commentRepository;
    private final IssueRepository issueRepository;
    private final PullRequestRepository pullRequestRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final EntityManager entityManager;

    private final Clock clock;

    public GitLabIssueCommentProcessor(
            GitLabUserService gitLabUserService,
            IssueCommentRepository commentRepository,
            IssueRepository issueRepository,
            PullRequestRepository pullRequestRepository,
            UserRepository userRepository,
            LabelRepository labelRepository,
            GitLabProperties gitLabProperties,
            ApplicationEventPublisher eventPublisher,
            EntityManager entityManager,
            Clock clock) {
        super(gitLabUserService, userRepository, labelRepository, gitLabProperties);
        this.entityManager = entityManager;
        this.commentRepository = commentRepository;
        this.issueRepository = issueRepository;
        this.pullRequestRepository = pullRequestRepository;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
    }

    /** Keep only the fact that the discussion contains a note that feedback readers might not see. */
    public void recordInternalNote(GitLabNoteEventDTO event, ProcessingContext context) {
        var repository = context.repository();
        var scope = context.scopeId();
        if (repository == null || scope == null) return;
        var issue = event.issue();
        var mergeRequest = event.mergeRequest();
        if ("Issue".equals(event.noteableType()) && issue != null && issue.iid() != null)
            issueRepository.recordUnstoredNote(
                    scope,
                    Objects.requireNonNull(repository.getId()),
                    issue.iid(),
                    Issue.class,
                    Issue.UnstoredNotes.INTERNAL);
        if ("MergeRequest".equals(event.noteableType()) && mergeRequest != null && mergeRequest.iid() != null)
            issueRepository.recordUnstoredNote(
                    scope,
                    Objects.requireNonNull(repository.getId()),
                    mergeRequest.iid(),
                    PullRequest.class,
                    Issue.UnstoredNotes.INTERNAL);
    }

    @Transactional
    @Nullable
    public IssueComment processIssueNote(GitLabNoteEventDTO event, ProcessingContext context) {
        NoteAttributes attrs = event.objectAttributes();
        EmbeddedIssue embeddedIssue = event.issue();
        if (attrs == null || attrs.id() == null || embeddedIssue == null || embeddedIssue.iid() == null) {
            log.warn("Skipped issue note: reason=missingData");
            return null;
        }
        Issue parent = issueRepository
                .findByRepositoryIdAndNumber(
                        Objects.requireNonNull(context.repository()).getId(), embeddedIssue.iid())
                .orElse(null);
        if (skipsNoteOfErasedAuthor(attrs.authorId(), Objects.requireNonNull(context.providerId()))) {
            if (parent != null)
                withholdErasedNote(attrs.id(), context.providerId(), parent, EventContext.from(context));
            return null;
        }

        if (parent == null) {
            parent = createMinimalIssueWithRetry(embeddedIssue, event, context);
            if (parent == null) {
                log.warn(
                        "Skipped issue note: reason=failedToCreateParent, issueIid={}, noteId={}",
                        embeddedIssue.iid(),
                        attrs.id());
                return null;
            }
        }

        User author = findAuthor(attrs.authorId(), event.user(), Objects.requireNonNull(context.providerId()));
        return processCommentInternal(attrs, parent, author, context);
    }

    @Transactional
    @Nullable
    public IssueComment processMergeRequestNote(GitLabNoteEventDTO event, ProcessingContext context) {
        NoteAttributes attrs = event.objectAttributes();
        EmbeddedMergeRequest embeddedMr = event.mergeRequest();
        if (attrs == null || attrs.id() == null || embeddedMr == null || embeddedMr.iid() == null) {
            log.warn("Skipped MR note: reason=missingData");
            return null;
        }
        // PullRequest extends Issue, so findByRepositoryIdAndNumber works
        PullRequest parent = pullRequestRepository
                .findByRepositoryIdAndNumber(
                        Objects.requireNonNull(context.repository()).getId(), embeddedMr.iid())
                .orElse(null);
        if (skipsNoteOfErasedAuthor(attrs.authorId(), Objects.requireNonNull(context.providerId()))) {
            if (parent != null)
                withholdErasedNote(attrs.id(), context.providerId(), parent, EventContext.from(context));
            return null;
        }

        if (parent == null) {
            parent = createMinimalPullRequestWithRetry(embeddedMr, event, context);
            if (parent == null) {
                log.warn(
                        "Skipped MR note: reason=failedToCreateParent, mrIid={}, noteId={}",
                        embeddedMr.iid(),
                        attrs.id());
                return null;
            }
        }

        User author = findAuthor(attrs.authorId(), event.user(), Objects.requireNonNull(context.providerId()));
        return processCommentInternal(attrs, parent, author, context);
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
        if (suppliedParent == null) {
            log.warn("Skipped sync note: reason=nullParent, noteId={}", data.id());
            return null;
        }

        // Sync returns a detached parent; event references must use this transaction's
        // relationships.
        Issue parent = issueRepository
                .findById(Objects.requireNonNull(suppliedParent.getId()))
                .orElseThrow(() -> new IllegalStateException("The comment's reviewed work no longer exists"));

        // The author comes before the row lock, as on the webhook, so both paths take the locks in one order.
        User author = findOrCreateAuthor(authorOf(data), providerId);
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
            comment.setProvider(parent.getProvider());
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
        // A note with no parent is another parent's note too.
        if (stored.filter(comment -> comment.getIssue() == null
                        || !Objects.equals(comment.getIssue().getId(), parent.getId()))
                .isEmpty()) return false;
        log.warn("Skipped note: reason=belongsToAnotherParent, noteId={}", noteId);
        return true;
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
        // An older hook would restore older words (sync-lifecycle.mdx).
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
            comment.setProvider(Objects.requireNonNull(context.provider()));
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

    @Nullable
    private Issue createMinimalIssueWithRetry(EmbeddedIssue dto, GitLabNoteEventDTO event, ProcessingContext context) {
        try {
            return createMinimalIssue(dto, event, context);
        } catch (DataIntegrityViolationException e) {
            log.debug("Concurrent issue creation, looking up: iid={}", dto.iid());
            return issueRepository
                    .findByRepositoryIdAndNumber(
                            Objects.requireNonNull(context.repository()).getId(), dto.iid())
                    .orElse(null);
        }
    }

    @Nullable
    private Issue createMinimalIssue(EmbeddedIssue dto, GitLabNoteEventDTO event, ProcessingContext context) {
        Repository repository = Objects.requireNonNull(context.repository());
        if (repository == null || dto.id() == null) return null;

        Issue issue = new Issue();
        issue.setNativeId(dto.id());
        issue.setProvider(Objects.requireNonNull(context.provider()));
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

    @Nullable
    private PullRequest createMinimalPullRequestWithRetry(
            EmbeddedMergeRequest dto, GitLabNoteEventDTO event, ProcessingContext context) {
        try {
            return createMinimalPullRequest(dto, event, context);
        } catch (DataIntegrityViolationException e) {
            log.debug("Concurrent MR creation, looking up: iid={}", dto.iid());
            return pullRequestRepository
                    .findByRepositoryIdAndNumber(
                            Objects.requireNonNull(context.repository()).getId(), dto.iid())
                    .orElse(null);
        }
    }

    @Nullable
    private PullRequest createMinimalPullRequest(
            EmbeddedMergeRequest dto, GitLabNoteEventDTO event, ProcessingContext context) {
        Repository repository = Objects.requireNonNull(context.repository());
        if (repository == null || dto.id() == null) return null;

        PullRequest pr = new PullRequest();
        pr.setNativeId(dto.id());
        pr.setProvider(Objects.requireNonNull(context.provider()));
        pr.setNumber(dto.iid());
        pr.setTitle(Objects.requireNonNullElse(sanitize(dto.title()), ""));
        pr.setBody(sanitize(dto.description()));
        Issue.State mappedState = convertMrState(dto.state());
        pr.setState(mappedState);
        pr.setHtmlUrl(dto.url());
        pr.setAuthor(findAuthor(dto.authorId(), event.user(), Objects.requireNonNull(context.providerId())));
        pr.setDraft(dto.draft());
        pr.setMerged(mappedState == Issue.State.MERGED);
        pr.setAdditions(0);
        pr.setDeletions(0);
        pr.setChangedFiles(0);
        pr.setCommits(0);
        pr.setHeadRefName(dto.sourceBranch());
        pr.setBaseRefName(dto.targetBranch());
        pr.setCreatedAt(parseGitLabTimestamp(dto.createdAt()));
        pr.setUpdatedAt(parseGitLabTimestamp(dto.updatedAt()));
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
