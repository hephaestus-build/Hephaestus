package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.dto.GitHubPullRequestReviewEventDTO;
import de.tum.cit.aet.hephaestus.context.sync.events.WorkEventHandling;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Handles GitHub pull_request_review webhook events.
 * <p>
 * This handler processes reviews on Pull Requests. The webhook includes
 * embedded PR data, which we use to create a stub PR entity if the PR
 * webhook hasn't arrived yet (message ordering issue).
 * <p>
 * <b>Key Design Decision:</b> We use processWithParentCreation to handle the case
 * where the review webhook arrives before the PR webhook. This creates a minimal
 * PR stub from the webhook data, which will be hydrated later by the PR webhook
 * or scheduled sync. This prevents data loss that occurred due to message ordering.
 *
 * @see GitHubPullRequestReviewProcessor#processWithParentCreation
 */
@Component
public class GitHubPullRequestReviewEventHandler extends WorkEventHandling<GitHubPullRequestReviewEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitHubPullRequestReviewEventHandler.class);

    private final ProcessingContextFactory contextFactory;
    private final GitHubPullRequestReviewProcessor reviewProcessor;

    GitHubPullRequestReviewEventHandler(
            ProcessingContextFactory contextFactory, GitHubPullRequestReviewProcessor reviewProcessor) {
        this.contextFactory = contextFactory;
        this.reviewProcessor = reviewProcessor;
    }

    @Override
    public String tool() {
        return "github";
    }

    @Override
    public String eventName() {
        return "repository.pull_request_review";
    }

    @Override
    protected Class<GitHubPullRequestReviewEventDTO> payloadType() {
        return GitHubPullRequestReviewEventDTO.class;
    }

    @Override
    protected void handlePayload(Event delivery, GitHubPullRequestReviewEventDTO event, EventSteps attempt) {
        writeOnce(attempt, () -> handleEvent(delivery, event));
    }

    private void handleEvent(Event delivery, GitHubPullRequestReviewEventDTO event) {
        var reviewDto = event.review();
        var prDto = event.pullRequest();

        if (reviewDto == null || prDto == null) {
            log.warn("Received pull_request_review event with missing data: action={}", event.action());
            return;
        }

        log.debug(
                "Received pull_request_review event: action={}, prNumber={}, reviewId={}, repoName={}",
                event.action(),
                prDto.number(),
                reviewDto.id(),
                event.repository() != null ? sanitizeForLog(event.repository().fullName()) : "unknown");

        ProcessingContext context =
                contextFactory.forWebhookEvent(delivery, event).orElse(null);
        if (context == null) {
            return;
        }

        // Delegate to processor based on action
        // Use processWithParentCreation to handle the case where the PR webhook
        // hasn't arrived yet. This creates a minimal PR stub from the webhook data
        // instead of losing the review.
        if (event.actionType() == GitHubEventAction.PullRequestReview.DISMISSED) {
            if (reviewDto.id() == null) {
                log.warn("Skipped review dismissal: reason=missingReviewId");
                return;
            }
            reviewProcessor.processDismissed(reviewDto.id(), reviewDto.updatedAt(), context);
        } else {
            reviewProcessor.processWithParentCreation(reviewDto, prDto, context);
        }
    }
}
