package de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.BaseGitHubProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.GitHubIssueProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.dto.GitHubIssueCommentEventDTO.GitHubCommentDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.GitHubPullRequestParents;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.AuthorAssociation;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.deleteditem.DeletedItemKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.deleteditem.DeletedItems;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.spi.SyncedReviewCommand;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunWriteCheck;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Processor for GitHub issue comments.
 * <p>
 * This service handles the conversion of GitHubCommentDTO to IssueComment entities,
 * persists them, and publishes appropriate domain events.
 * <p>
 * <b>Design Principles:</b>
 * <ul>
 * <li>Single processing path for all data sources (sync and webhooks)</li>
 * <li>Idempotent operations via upsert pattern</li>
 * <li>Domain events published for reactive feature development</li>
 * <li>Works exclusively with DTOs for complete field coverage</li>
 * </ul>
 */
@Service
public class GitHubIssueCommentProcessor extends BaseGitHubProcessor {

    private static final Logger log = LoggerFactory.getLogger(GitHubIssueCommentProcessor.class);

    private final IssueCommentRepository commentRepository;
    private final IssueRepository issueRepository;
    private final PullRequestRepository pullRequestRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final GitHubIssueProcessor issueProcessor;
    private final GitHubPullRequestParents pullRequestParents;
    private final DeletedItems deletedItems;
    private final SyncRunWriteCheck writeCheck;

    public GitHubIssueCommentProcessor(
            IssueCommentRepository commentRepository,
            IssueRepository issueRepository,
            PullRequestRepository pullRequestRepository,
            UserRepository userRepository,
            GitHubUserProcessor gitHubUserProcessor,
            ApplicationEventPublisher eventPublisher,
            GitHubIssueProcessor issueProcessor,
            GitHubPullRequestParents pullRequestParents,
            DeletedItems deletedItems,
            SyncRunWriteCheck writeCheck) {
        super(userRepository, null, null, gitHubUserProcessor);
        this.commentRepository = commentRepository;
        this.issueRepository = issueRepository;
        this.pullRequestRepository = pullRequestRepository;
        this.eventPublisher = eventPublisher;
        this.issueProcessor = issueProcessor;
        this.pullRequestParents = pullRequestParents;
        this.deletedItems = deletedItems;
        this.writeCheck = writeCheck;
    }

    /**
     * Process a GitHub comment DTO and persist it as an IssueComment entity.
     * <p>
     * This method requires the parent issue/PR to already exist in the database.
     * For webhook processing where the parent might not exist, use
     * {@link #processWithParentCreation(GitHubCommentDTO, GitHubIssueDTO, ProcessingContext)} instead.
     *
     * @param dto the GitHub comment DTO
     * @param issueNumber the issue number within the repository (natural key, consistent across all sources)
     * @param context processing context with scope information (must contain repository)
     * @return the persisted IssueComment entity, or null if processing failed
     */
    @Transactional
    public @Nullable IssueComment process(
            @Nullable GitHubCommentDTO dto, int issueNumber, ProcessingContext context, CommentRead read) {
        if (dto == null || dto.id() == null) {
            log.warn("Skipped comment processing: reason=nullOrMissingId");
            return null;
        }

        if (context.repository() == null) {
            log.warn("Skipped comment processing: reason=noRepository, commentId={}", dto.id());
            return null;
        }

        Issue issue = findParent(context.repository(), issueNumber, context);
        if (issue == null) {
            log.warn(
                    "Skipped comment processing: reason=parentNotFound, repoId={}, issueNumber={}, commentId={}",
                    context.repository().getId(),
                    issueNumber,
                    dto.id());
            return null;
        }

        return processCommentInternal(dto, issue, context, read);
    }

    /**
     * Process a GitHub comment DTO and persist it as an IssueComment entity,
     * creating a minimal parent entity (Issue or PullRequest) if it doesn't exist.
     * <p>
     * This method solves the message ordering problem where comment webhooks arrive
     * before the parent issue/PR webhook. Instead of failing and retrying, we create
     * a minimal parent entity from the webhook's embedded issue data. The full entity
     * will be updated later when the proper issue/PR webhook arrives or during GraphQL sync.
     * <p>
     * <b>Why this approach?</b>
     * <ul>
     *   <li>GitHub sends issue_comment events for both issues AND pull requests</li>
     *   <li>The webhook includes full issue data (id, number, title, body, state, etc.)</li>
     *   <li>For PRs, the issue.pull_request field is populated (minimal info)</li>
     *   <li>Creating a stub entity is better than losing data or retrying indefinitely</li>
     * </ul>
     *
     * @param dto the GitHub comment DTO
     * @param issueDto the GitHub issue DTO from the webhook (contains parent entity data)
     * @param context processing context with scope information
     * @return the persisted IssueComment entity, or null if processing failed
     */
    @Transactional
    public @Nullable IssueComment processWithParentCreation(
            GitHubCommentDTO dto, GitHubIssueDTO issueDto, ProcessingContext context) {
        return storeWithParent(dto, issueDto, context);
    }

    private @Nullable IssueComment storeWithParent(
            GitHubCommentDTO dto, GitHubIssueDTO issueDto, ProcessingContext context) {
        if (dto == null || dto.id() == null) {
            log.warn("Skipped comment processing: reason=nullOrMissingId");
            return null;
        }

        if (context.repository() == null) {
            log.warn("Skipped comment processing: reason=noRepository, commentId={}", dto.id());
            return null;
        }

        if (issueDto.number() <= 0) {
            log.warn(
                    "Skipped comment processing: reason=invalidIssueNumber, issueNumber={}, commentId={}",
                    issueDto.number(),
                    dto.id());
            return null;
        }

        Issue issue = findParent(context.repository(), issueDto.number(), context);

        if (issue == null) {
            issue = issueDto.isPullRequest()
                    ? pullRequestParents.store(issueDto, context)
                    : issueProcessor.processStub(issueDto, context);
            if (issue == null) {
                log.warn(
                        "Skipped comment processing: reason=noParent, repoId={}, issueNumber={}, commentId={}",
                        context.repository().getId(),
                        issueDto.number(),
                        dto.id());
                return null;
            }
        }

        return processCommentInternal(dto, issue, context, CommentRead.UNCONFIRMED);
    }

    /**
     * Stores a delivered comment as {@link #processWithParentCreation} does.
     *
     * @return the delivered text, or the stored one when a newer edit is stored already; null when no comment is
     *     stored, such as one that GitHub deleted. The database keeps no text of an erased author, but this can return
     *     the delivered one: a caller that acts on it checks the author itself.
     */
    @Transactional
    public @Nullable String storeDelivery(GitHubCommentDTO dto, GitHubIssueDTO issueDto, ProcessingContext context) {
        var comment = storeWithParent(dto, issueDto, context);
        return comment == null ? null : comment.getBody();
    }

    /**
     * Internal method that processes a comment given a resolved parent Issue/PR.
     */
    private @Nullable IssueComment processCommentInternal(
            GitHubCommentDTO dto, Issue issue, ProcessingContext context, CommentRead read) {
        Long issueId = issue.getId();
        Long commentId = Objects.requireNonNull(dto.id());
        Long providerId = Objects.requireNonNull(context.providerId());
        long repositoryId = Objects.requireNonNull(context.repository()).getId();
        if (deletedItems.contains(repositoryId, DeletedItemKind.COMMENT, commentId)) {
            log.debug("Skipped comment: reason=deletedOnGitHub, commentId={}", commentId);
            return null;
        }
        Optional<IssueComment> existingOpt =
                commentRepository.findForUpdateByNativeIdAndProviderId(commentId, providerId);
        boolean isNew = existingOpt.isEmpty();
        // An older payload would restore older words (sync-lifecycle.mdx).
        if (!isNew
                && dto.updatedAt() != null
                && existingOpt.get().getUpdatedAt() != null
                && dto.updatedAt().isBefore(existingOpt.get().getUpdatedAt())) {
            log.debug(
                    "Skipped stale comment update: commentId={}",
                    existingOpt.get().getId());
            return existingOpt.get();
        }

        IssueComment comment = existingOpt.orElseGet(IssueComment::new);
        Set<String> changedFields = new HashSet<>();

        // Set nativeId and provider for new comments
        if (isNew) {
            comment.setNativeId(commentId);
            comment.setProviderId(Objects.requireNonNull(context.providerId()));
        }

        // Update body if changed
        if (dto.body() != null && !dto.body().equals(comment.getBody())) {
            changedFields.add("body");
            comment.setBody(dto.body());
        }

        // Set html URL (only on create typically)
        if (dto.htmlUrl() != null && !dto.htmlUrl().equals(comment.getHtmlUrl())) {
            changedFields.add("htmlUrl");
            comment.setHtmlUrl(dto.htmlUrl());
        }

        // Set timestamps
        if (dto.createdAt() != null) {
            comment.setCreatedAt(dto.createdAt());
        }
        if (dto.updatedAt() != null) {
            comment.setUpdatedAt(dto.updatedAt());
        }

        // Set author association
        AuthorAssociation authorAssociation = AuthorAssociation.fromString(dto.authorAssociation());
        if (!authorAssociation.equals(comment.getAuthorAssociation())) {
            changedFields.add("authorAssociation");
            comment.setAuthorAssociation(authorAssociation);
        }

        // Set issue relationship
        comment.setIssue(issue);

        // Link author if present and not already set. A marked row takes none: the trigger discards it, so the
        // event must not name it (#6208).
        if (dto.author() != null && comment.getAuthor() == null && !comment.isAuthoredTextErased()) {
            User author = findOrCreateAuthor(dto.author(), providerId);
            if (author != null) {
                comment.setAuthor(author);
                changedFields.add("author");
            }
        }

        IssueComment saved = commentRepository.save(comment);

        // Publish domain events with DTOs (safe for async handlers)
        if (isNew) {
            eventPublisher.publishEvent(new ScmDomainEvent.CommentCreated(
                    ScmEventPayload.CommentData.from(saved), issueId, EventContext.from(context)));
            if (context.source() != DataSource.WEBHOOK
                    && context.scopeId() != null
                    && issue instanceof PullRequest pull
                    && read.canRecover(commentId, dto.body(), dto.createdAt(), dto.updatedAt(), pull.getHeadRefOid())) {
                var author = dto.author();
                Long authorId = author == null || author.bot() ? null : author.getDatabaseId();
                if (authorId != null) {
                    var repository = Objects.requireNonNull(context.repository());
                    eventPublisher.publishEvent(new SyncedReviewCommand(
                            IntegrationKind.GITHUB,
                            context.scopeId(),
                            read.connectionId(),
                            issueId,
                            providerId,
                            authorId,
                            commentId,
                            repository.getNativeId(),
                            repository.getNameWithOwner(),
                            issue.getNumber(),
                            issue.getNativeId(),
                            null,
                            dto.createdAt()));
                }
            }
            log.debug("Created comment: commentId={}, issueId={}", saved.getId(), issueId);
        } else if (!changedFields.isEmpty()) {
            eventPublisher.publishEvent(new ScmDomainEvent.CommentUpdated(
                    ScmEventPayload.CommentData.from(saved), issueId, changedFields, EventContext.from(context)));
            log.debug("Updated comment: commentId={}, changedFields={}", saved.getId(), changedFields);
        }

        return saved;
    }

    /**
     * Delete an issue comment by ID, and remember the ID, so no later delivery stores the comment again.
     * Publishes a Deleted domain event.
     * <p>
     * IMPORTANT: For bidirectional @OneToMany with orphanRemoval=true,
     * we must remove the comment from the parent Issue's collection before deleting
     * to avoid TransientObjectException when Hibernate flushes the persistence context.
     *
     * @param dto the deleted comment from the event
     * @param context processing context
     */
    @Transactional
    public void delete(GitHubCommentDTO dto, ProcessingContext context) {
        Long commentId = dto.id();
        if (commentId == null) {
            return;
        }

        deletedItems.add(
                Objects.requireNonNull(context.repository()).getId(), DeletedItemKind.COMMENT, List.of(commentId));
        commentRepository
                .findByNativeIdAndProviderId(commentId, Objects.requireNonNull(context.providerId()))
                .ifPresent(comment -> {
                    Long issueId =
                            comment.getIssue() != null ? comment.getIssue().getId() : null;

                    // CRITICAL: Remove from parent Issue's collection BEFORE deleting
                    // to prevent TransientObjectException with orphanRemoval=true
                    Issue parentIssue = comment.getIssue();
                    if (parentIssue != null) {
                        parentIssue.getComments().remove(comment);
                    }

                    commentRepository.delete(comment);
                    eventPublisher.publishEvent(new ScmDomainEvent.CommentDeleted(
                            commentId, issueId, dto.nodeId(), EventContext.from(context)));
                    log.info("Deleted comment: commentId={}", commentId);
                });
    }

    /**
     * The stored parent of a comment on {@code number}. GitHub numbers issues and pull requests in one space
     * per repository, so a stored pull request of this provider is the parent even where an issue row with the
     * same number also exists; that issue row is the parent only without one. The issue row is not changed.
     */
    private @Nullable Issue findParent(Repository repository, int number, ProcessingContext context) {
        Optional<PullRequest> pullRequest = pullRequestRepository
                .findByRepositoryIdAndNumber(repository.getId(), number)
                .filter(pr -> Objects.equals(pr.getProviderId(), context.providerId()));
        if (context.providerType() == IdentityProviderType.GITHUB && pullRequest.isPresent()) {
            return pullRequest.get();
        }
        return issueRepository
                .findByRepositoryIdAndNumber(repository.getId(), number)
                .filter(issue -> Objects.equals(issue.getProviderId(), context.providerId()))
                .orElseGet(() -> pullRequest.orElse(null));
    }

    /** A bounded parent repair: the last comment id it covered and how many comments it moved. */
    public record ParentRepair(long lastId, int moved) {}

    /** The highest comment id {@link #moveToCanonicalParents} may move in this pass. */
    @Transactional(readOnly = true)
    public long canonicalParentCeiling(long repositoryId) {
        return commentRepository.findCanonicalParentCeiling(repositoryId);
    }

    /**
     * Moves one chunk of this repository's comments, ids in {@code (after, ceiling]}, from an issue row a stored
     * pull request contradicts to that pull request. Its own transaction, and a bulk update that clears the
     * persistence context, keep it apart from any managed parent and its orphan-removing comment collection.
     * Comment ids, content, authors, times and the source rows stay; no comment event is published, as only
     * the parent moved.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ParentRepair moveToCanonicalParents(long repositoryId, long after, long ceiling, int limit) {
        List<Long> ids = commentRepository.findCanonicalParentChunk(repositoryId, after, ceiling, limit);
        if (ids.isEmpty()) {
            return new ParentRepair(ceiling, 0);
        }
        long last = ids.getLast();
        writeCheck.checkWithConnection();
        return new ParentRepair(last, commentRepository.moveToCanonicalPullRequest(repositoryId, ids));
    }
}
