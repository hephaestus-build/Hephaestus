package de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewCommand;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewCommandStored;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubDeliveries;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubWaitingEvents;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubIssueProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.dto.GitHubIssueCommentEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.dto.GitHubIssueCommentEventDTO.GitHubCommentDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.sync.events.WorkEventHandling;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Handles GitHub issue_comment webhook events.
 * <p>
 * This handler processes comments on both Issues and Pull Requests. GitHub sends
 * issue_comment events for both entity types, with a pull_request field present
 * when the comment is on a PR.
 * <p>
 * <b>Key Design Decision:</b> For Issues, we always process the parent entity first
 * to ensure it exists. For PRs, we rely on the comment processor to create a stub
 * PR entity if needed, since the PR webhook may not have arrived yet, so message ordering
 * cannot leave a comment without its parent.
 *
 * @see GitHubIssueCommentProcessor#storeDelivery
 */
@Component
@ConditionalOnServerRole
public class GitHubIssueCommentEventHandler extends WorkEventHandling<GitHubIssueCommentEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitHubIssueCommentEventHandler.class);

    private final ProcessingContextFactory contextFactory;
    private final GitHubDeliveries deliveries;
    private final GitHubIssueProcessor issueProcessor;
    private final GitHubIssueCommentProcessor commentProcessor;
    private final PullRequestRepository pullRequests;
    private final ApplicationEventPublisher events;
    private final GitHubWaitingEvents waitingEvents;

    GitHubIssueCommentEventHandler(
            ProcessingContextFactory contextFactory,
            GitHubIssueProcessor issueProcessor,
            GitHubIssueCommentProcessor commentProcessor,
            PullRequestRepository pullRequests,
            ApplicationEventPublisher events,
            GitHubWaitingEvents waitingEvents,
            GitHubDeliveries deliveries) {
        this.contextFactory = contextFactory;
        this.deliveries = deliveries;
        this.issueProcessor = issueProcessor;
        this.commentProcessor = commentProcessor;
        this.pullRequests = pullRequests;
        this.events = events;
        this.waitingEvents = waitingEvents;
    }

    @Override
    public String tool() {
        return "github";
    }

    @Override
    public String eventName() {
        return "repository.issue_comment";
    }

    @Override
    protected Class<GitHubIssueCommentEventDTO> payloadType() {
        return GitHubIssueCommentEventDTO.class;
    }

    @Override
    protected void handlePayload(Event delivery, GitHubIssueCommentEventDTO event, EventSteps attempt) {
        event.deletedItem().ifPresent(item -> waitingEvents.end(delivery, item, attempt));
        refresh(attempt, () -> handleEvent(delivery, event, attempt));
        deliveries.issue(delivery, event, attempt);
    }

    private void handleEvent(Event delivery, GitHubIssueCommentEventDTO event, EventSteps attempt) {
        var commentDto = event.comment();
        var issueDto = event.issue();
        var repository = event.repository();
        var action = event.actionType();

        if (commentDto == null || issueDto == null) {
            log.warn("Received issue_comment event with missing data: action={}", action);
            return;
        }

        log.debug(
                "Received issue_comment event: action={}, issueNumber={}, commentId={}, repoName={}, isPullRequest={}",
                action,
                issueDto.number(),
                commentDto.id(),
                repository != null ? sanitizeForLog(repository.fullName()) : "unknown",
                issueDto.isPullRequest());

        ProcessingContext context =
                contextFactory.forWebhookEvent(delivery, event).orElse(null);
        if (context == null) {
            return;
        }

        // A deletion stores nothing, not even the issue of its payload.
        if (action == GitHubEventAction.IssueComment.DELETED) {
            commentProcessor.delete(commentDto, issueDto, context);
            return;
        }

        // For regular Issues: process the Issue first to ensure it exists.
        // This creates/updates the Issue entity before we try to attach a comment.
        if (!issueDto.isPullRequest()) {
            issueProcessor.process(issueDto, context);
        }
        // For PRs: We don't call issueProcessor.process() because that would create
        // an Issue entity with discriminator "ISSUE", but we need "PULL_REQUEST".
        // The PR should be created by pull_request webhooks, but due to message
        // ordering, the comment may arrive first. The comment processor will handle
        // creating a stub PR if needed.

        // Use storeDelivery to handle the case where the parent
        // entity (Issue or PR) doesn't exist yet. This creates a minimal
        // entity from the webhook data instead of failing.
        String storedBody = commentProcessor.storeDelivery(commentDto, issueDto, context);
        if (action == GitHubEventAction.IssueComment.CREATED
                && issueDto.isPullRequest()
                && delivery.connectionId() != null) {
            publishReviewCommand(commentDto, storedBody, issueDto, context, delivery.connectionId(), attempt);
        }
    }

    /**
     * Publishes {@code /hephaestus review} on a new pull request comment, as the GitLab note handler does for a merge
     * request. An edited comment, an app's or bot's comment, and a comment with any other text do not count. The
     * listener resolves the commenter by the provider's own user id, never by login.
     *
     * @param storedBody what {@link GitHubIssueCommentProcessor#storeDelivery} returned for the comment
     */
    private void publishReviewCommand(
            GitHubCommentDTO comment,
            @Nullable String storedBody,
            GitHubIssueDTO pullRequest,
            ProcessingContext context,
            long connectionId,
            EventSteps attempt) {
        if (!ReviewCommand.matches(comment.body())) {
            return;
        }
        Long scopeId = context.scopeId();
        int number = pullRequest.number();
        // A late delivery can carry a command that its author has since deleted or edited away.
        if (!ReviewCommand.matches(storedBody)) {
            log.info(
                    "Skipped review command: reason={}, workspaceId={}, pullRequest={}",
                    storedBody == null ? "commentNotStored" : "commentChanged",
                    scopeId,
                    number);
            return;
        }
        if (attempt.isTooLateToRespond()) {
            log.info("Skipped review command: reason=tooLate, workspaceId={}", scopeId);
            attempt.unanswered(Unanswered.TOO_LATE);
            return;
        }
        var author = comment.author();
        Long authorId = author == null || author.bot() ? null : author.id();
        var repository = context.repository();
        Long serverId = context.serverId();
        Long commentId = comment.id();
        if (authorId == null || scopeId == null || repository == null || serverId == null || commentId == null) {
            log.info("Skipped review command: reason=unattributed, commentId={}, pullRequest={}", comment.id(), number);
            return;
        }
        pullRequests
                .findByRepositoryIdAndNumber(repository.getId(), number)
                .ifPresent(pull -> events.publishEvent(new ReviewCommandStored(
                        IntegrationKind.GITHUB,
                        scopeId,
                        connectionId,
                        serverId,
                        pull.getId(),
                        authorId,
                        commentId,
                        GitHubIssueCommentProcessor.thread(commentId))));
    }
}
