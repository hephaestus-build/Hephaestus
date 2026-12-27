package de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreviewcomment;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubEventResources;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubEventType;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubWaitingEvents;
import de.tum.cit.aet.hephaestus.work.scm.github.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreviewcomment.dto.GitHubPullRequestReviewCommentEventDTO;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Handles GitHub pull_request_review_comment webhook events.
 * <p>
 * This handler processes review comments on Pull Requests. The webhook includes
 * embedded PR data, which we use to create a stub PR entity if the PR
 * webhook hasn't arrived yet (message ordering issue).
 * <p>
 * <b>Key Design Decision:</b> We use processCreatedWithParentCreation to handle the case
 * where the review comment webhook arrives before the PR webhook. This creates a minimal
 * PR stub from the webhook data, which will be hydrated later by the PR webhook
 * or scheduled sync. This prevents data loss that occurred due to message ordering.
 *
 * @see GitHubPullRequestReviewCommentProcessor#processCreatedWithParentCreation
 */
@Component
public class GitHubPullRequestReviewCommentEventHandler
        implements ProviderEventHandler<GitHubPullRequestReviewCommentEventDTO> {
    private static final EventTypeKey KEY = new EventTypeKey(
            IntegrationKind.GITHUB, "repository." + GitHubEventType.PULL_REQUEST_REVIEW_COMMENT.getValue());

    private static final Logger log = LoggerFactory.getLogger(GitHubPullRequestReviewCommentEventHandler.class);

    private final ProcessingContextFactory contextFactory;
    private final GitHubPullRequestReviewCommentProcessor commentProcessor;
    private final GitHubWaitingEvents waitingEvents;

    GitHubPullRequestReviewCommentEventHandler(
            ProcessingContextFactory contextFactory,
            GitHubPullRequestReviewCommentProcessor commentProcessor,
            GitHubWaitingEvents waitingEvents) {
        this.contextFactory = contextFactory;
        this.commentProcessor = commentProcessor;
        this.waitingEvents = waitingEvents;
    }

    @Override
    public EventTypeKey key() {
        return KEY;
    }

    @Override
    public Class<GitHubPullRequestReviewCommentEventDTO> payloadType() {
        return GitHubPullRequestReviewCommentEventDTO.class;
    }

    @Override
    public void handle(GitHubPullRequestReviewCommentEventDTO event, EventAttempt attempt) {
        var comment = event.comment();
        if (event.actionType() == GitHubEventAction.PullRequestReviewComment.DELETED && comment != null)
            waitingEvents.end(GitHubEventResources.reviewComment(comment.id()), attempt);
        attempt.once(() -> handleEvent(event));
    }

    private void handleEvent(GitHubPullRequestReviewCommentEventDTO event) {
        var commentDto = event.comment();
        var prDto = event.pullRequest();

        if (commentDto == null || prDto == null) {
            log.warn("Received pull_request_review_comment event with missing data: action={}", event.action());
            return;
        }

        log.debug(
                "Received pull_request_review_comment event: action={}, prNumber={}, commentId={}, repoName={}",
                event.action(),
                prDto.number(),
                commentDto.id(),
                event.repository() != null ? sanitizeForLog(event.repository().fullName()) : "unknown");

        ProcessingContext context = contextFactory.forWebhookEvent(event).orElse(null);
        if (context == null) {
            return;
        }

        Long prId = prDto.getDatabaseId();
        if (prId == null && event.actionType() != GitHubEventAction.PullRequestReviewComment.CREATED) {
            log.warn("Skipped review comment mutation: reason=missingPullRequestId");
            return;
        }

        // Delegate to processor based on action
        // Use processCreatedWithParentCreation to handle the case where the PR webhook
        // hasn't arrived yet. This creates a minimal PR stub from the webhook data
        // instead of losing the comment.
        switch (event.actionType()) {
            case GitHubEventAction.PullRequestReviewComment.DELETED ->
                commentProcessor.processDeleted(
                        commentDto.id(), Objects.requireNonNull(prId), commentDto.nodeId(), context);
            case GitHubEventAction.PullRequestReviewComment.CREATED ->
                commentProcessor.processCreatedWithParentCreation(commentDto, prDto, context);
            case GitHubEventAction.PullRequestReviewComment.EDITED ->
                commentProcessor.processEdited(commentDto, Objects.requireNonNull(prId), context);
            default ->
                log.debug(
                        "Skipped pull_request_review_comment event: reason=unhandledAction, action={}", event.action());
        }
    }
}
