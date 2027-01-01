package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncedReviewCommand;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.BaseGitHubProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.deleteditem.DeletedItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.deleteditem.DeletedItems;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.events.GitHubPayloads;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubIssueProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.dto.GitHubIssueCommentEventDTO.GitHubCommentDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestParents;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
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

    public GitHubIssueCommentProcessor(
            IssueCommentRepository commentRepository,
            IssueRepository issueRepository,
            PullRequestRepository pullRequestRepository,
            ProviderUserRepository userRepository,
            GitHubUserProcessor gitHubUserProcessor,
            ApplicationEventPublisher eventPublisher,
            GitHubIssueProcessor issueProcessor,
            GitHubPullRequestParents pullRequestParents,
            DeletedItems deletedItems) {
        super(userRepository, null, null, gitHubUserProcessor);
        this.commentRepository = commentRepository;
        this.issueRepository = issueRepository;
        this.pullRequestRepository = pullRequestRepository;
        this.eventPublisher = eventPublisher;
        this.issueProcessor = issueProcessor;
        this.pullRequestParents = pullRequestParents;
        this.deletedItems = deletedItems;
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

        GitHubWork issue = findParent(context.repository(), issueNumber);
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

        GitHubWork issue = findParent(context.repository(), issueDto.number());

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
            GitHubCommentDTO dto, GitHubWork issue, ProcessingContext context, CommentRead read) {
        Long issueId = issue.getId();
        Long commentId = Objects.requireNonNull(dto.id());
        Long serverId = Objects.requireNonNull(context.serverId());
        long repositoryId = Objects.requireNonNull(context.repository()).getId();
        if (deletedItems.contains(repositoryId, DeletedItemKind.COMMENT, commentId)) {
            log.debug("Skipped comment: reason=deletedOnGitHub, commentId={}", commentId);
            return null;
        }
        Optional<IssueComment> existingOpt = commentRepository.findForUpdateByNativeIdAndServerId(commentId, serverId);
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
            comment.setServerId(Objects.requireNonNull(context.serverId()));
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

        comment.setWork(issue);

        // Link author if present and not already set. A marked row takes none: the trigger discards it, so the
        // event must not name it (#6208).
        if (dto.author() != null && comment.getAuthor() == null && !comment.isAuthoredTextErased()) {
            ProviderUser author = findOrCreateAuthor(dto.author(), serverId);
            if (author != null) {
                comment.setAuthor(author);
                changedFields.add("author");
            }
        }

        IssueComment saved = commentRepository.save(comment);

        // Publish domain events with DTOs (safe for async handlers)
        if (isNew) {
            eventPublisher.publishEvent(
                    new ScmDomainEvent.CommentCreated(GitHubPayloads.commentData(saved), issueId, context.event()));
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
                            serverId,
                            authorId,
                            commentId,
                            repository.getNativeId(),
                            replyAddress(repository, issue.getNumber()),
                            dto.createdAt()));
                }
            }
            log.debug("Created comment: commentId={}, issueId={}", saved.getId(), issueId);
        } else if (!changedFields.isEmpty()) {
            eventPublisher.publishEvent(new ScmDomainEvent.CommentUpdated(
                    GitHubPayloads.commentData(saved), issueId, changedFields, context.event()));
            log.debug("Updated comment: commentId={}, changedFields={}", saved.getId(), changedFields);
        }

        return saved;
    }

    /** Where an answer to a comment goes: the conversation of the pull request, which has no threads. */
    static String replyAddress(Repository repository, int number) {
        return repository.getNameWithOwner() + "#" + number;
    }

    /**
     * Deletes the comment, and remembers its ID, so that no later delivery stores the comment again.
     *
     * @param dto the deleted comment from the event
     * @param issue the issue or pull request in this delivery
     * @param context processing context
     */
    @Transactional
    public void delete(GitHubCommentDTO dto, GitHubIssueDTO issue, ProcessingContext context) {
        Long commentId = dto.id();
        if (commentId == null) {
            return;
        }

        var repository = Objects.requireNonNull(context.repository());
        deletedItems.add(repository.getId(), DeletedItemKind.COMMENT, List.of(commentId));
        var parent = findParent(repository, issue.number());
        if (parent == null || parent.isPullRequest() != issue.isPullRequest()) return;
        // For a pull request the payload carries the issue id, not the pull request id.
        if (!issue.isPullRequest() && !Objects.equals(parent.getNativeId(), issue.getDatabaseId())) return;
        var stored = commentRepository.findForUpdateByNativeIdAndServerId(
                commentId, Objects.requireNonNull(context.serverId()));
        if (stored.isPresent()) {
            var comment = stored.get();
            if (!Objects.equals(comment.getWork().getId(), parent.getId())) return;
            commentRepository.delete(comment);
        }
        // Another workspace may already have removed the shared row.
        eventPublisher.publishEvent(
                new ScmDomainEvent.CommentDeleted(commentId, parent.getId(), dto.nodeId(), context.event()));
    }

    /** GitHub numbers issues and pull requests in one series, so a number names one of them. */
    private @Nullable GitHubWork findParent(Repository repository, int number) {
        Optional<? extends GitHubWork> pullRequest =
                pullRequestRepository.findByRepositoryIdAndNumber(repository.getId(), number);
        return pullRequest.isPresent()
                ? pullRequest.get()
                : issueRepository
                        .findByRepositoryIdAndNumber(repository.getId(), number)
                        .orElse(null);
    }
}
