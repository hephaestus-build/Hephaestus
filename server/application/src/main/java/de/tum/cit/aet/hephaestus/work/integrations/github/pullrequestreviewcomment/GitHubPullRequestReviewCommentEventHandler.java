package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewcomment;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubResource.Kind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.events.WorkEventHandling;
import de.tum.cit.aet.hephaestus.work.integrations.github.GitHubDeliveries;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubWaitingEvents;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewcomment.dto.GitHubPullRequestReviewCommentEventDTO;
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
@ConditionalOnServerRole
public class GitHubPullRequestReviewCommentEventHandler
        extends WorkEventHandling<GitHubPullRequestReviewCommentEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitHubPullRequestReviewCommentEventHandler.class);

    private final ProcessingContextFactory contextFactory;
    private final GitHubDeliveries deliveries;
    private final GitHubPullRequestReviewCommentProcessor commentProcessor;
    private final GitHubWaitingEvents waitingEvents;

    GitHubPullRequestReviewCommentEventHandler(
            ProcessingContextFactory contextFactory,
            GitHubPullRequestReviewCommentProcessor commentProcessor,
            GitHubWaitingEvents waitingEvents,
            GitHubDeliveries deliveries) {
        this.contextFactory = contextFactory;
        this.deliveries = deliveries;
        this.commentProcessor = commentProcessor;
        this.waitingEvents = waitingEvents;
    }

    @Override
    public String tool() {
        return "github";
    }

    @Override
    public String eventName() {
        return "repository.pull_request_review_comment";
    }

    @Override
    protected Class<GitHubPullRequestReviewCommentEventDTO> payloadType() {
        return GitHubPullRequestReviewCommentEventDTO.class;
    }

    @Override
    protected void handlePayload(Event delivery, GitHubPullRequestReviewCommentEventDTO event, EventSteps attempt) {
        var comment = event.comment();
        if (event.actionType() == GitHubEventAction.PullRequestReviewComment.DELETED && comment != null)
            waitingEvents.end(delivery, Kind.REVIEW_COMMENT.withId(comment.id()), attempt);
        refresh(attempt, () -> handleEvent(delivery, event));
        deliveries.review(delivery, event, attempt);
    }

    private void handleEvent(Event delivery, GitHubPullRequestReviewCommentEventDTO event) {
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

        ProcessingContext context =
                contextFactory.forWebhookEvent(delivery, event).orElse(null);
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
                commentProcessor.processDeleted(commentDto.id(), commentDto.nodeId(), prDto, context);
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
