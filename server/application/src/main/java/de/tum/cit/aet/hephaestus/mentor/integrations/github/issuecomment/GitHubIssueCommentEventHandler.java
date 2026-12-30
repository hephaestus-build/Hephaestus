package de.tum.cit.aet.hephaestus.mentor.integrations.github.issuecomment;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.actions.integrations.github.feedback.GitHubCommentReplySink;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.mentor.handler.events.MentorEventHandling;
import de.tum.cit.aet.hephaestus.mentor.scm.ReviewCommandPublisher;
import de.tum.cit.aet.hephaestus.mentor.scm.ReviewCommandPublisher.Command;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubWaitingEvents;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.GitHubIssueProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.dto.GitHubIssueCommentEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.dto.GitHubIssueCommentEventDTO.GitHubCommentDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.spi.ReviewCommand;
import de.tum.cit.aet.hephaestus.work.spi.SyncedReviewCommand;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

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
public class GitHubIssueCommentEventHandler extends MentorEventHandling<GitHubIssueCommentEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitHubIssueCommentEventHandler.class);

    private final ProcessingContextFactory contextFactory;
    private final GitHubIssueProcessor issueProcessor;
    private final GitHubIssueCommentProcessor commentProcessor;
    private final PullRequestRepository pullRequests;
    private final ReviewCommandPublisher commands;
    private final GitHubWaitingEvents waitingEvents;

    GitHubIssueCommentEventHandler(
            ProcessingContextFactory contextFactory,
            GitHubIssueProcessor issueProcessor,
            GitHubIssueCommentProcessor commentProcessor,
            PullRequestRepository pullRequests,
            ReviewCommandPublisher commands,
            GitHubWaitingEvents waitingEvents) {
        this.contextFactory = contextFactory;
        this.issueProcessor = issueProcessor;
        this.commentProcessor = commentProcessor;
        this.pullRequests = pullRequests;
        this.commands = commands;
        this.waitingEvents = waitingEvents;
    }

    // The pull request can be indexed in this transaction. Register the command before the comment commits.
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onSyncedCommand(SyncedReviewCommand command) {
        if (!IntegrationKind.GITHUB.equals(command.kind()) || !commands.canRecover(command)) return;
        commands.publish(new Command(
                command.kind(),
                command.workspaceId(),
                command.connectionId(),
                command.providerId(),
                command.pullRequestId(),
                command.authorId(),
                command.commentId(),
                GitHubCommentReplySink.address(command.repositoryPath(), command.pullRequestNumber())));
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
        writeOnce(attempt, () -> handleEvent(delivery, event, attempt));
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
            commentProcessor.delete(commentDto, context);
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
            return;
        }
        var author = comment.author();
        Long authorId = author == null || author.bot() ? null : author.id();
        var repository = context.repository();
        Long providerId = context.providerId();
        Long commentId = comment.id();
        if (authorId == null || scopeId == null || repository == null || providerId == null || commentId == null) {
            log.info("Skipped review command: reason=unattributed, commentId={}, pullRequest={}", comment.id(), number);
            return;
        }
        pullRequests
                .findByRepositoryIdAndNumber(repository.getId(), number)
                .ifPresent(pull -> commands.publish(new Command(
                        IntegrationKind.GITHUB,
                        scopeId,
                        connectionId,
                        providerId,
                        pull.getId(),
                        authorId,
                        commentId,
                        GitHubCommentReplySink.address(repository.getNameWithOwner(), number))));
    }
}
