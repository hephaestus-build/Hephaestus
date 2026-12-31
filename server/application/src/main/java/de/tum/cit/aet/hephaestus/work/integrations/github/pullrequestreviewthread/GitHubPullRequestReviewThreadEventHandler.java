package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewthread;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.work.events.WorkEventHandling;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.GitHubPullRequestProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewthread.dto.GitHubPullRequestReviewThreadEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.sync.ProviderStateVersion;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Handles GitHub pull_request_review_thread webhook events.
 */
@Component
public class GitHubPullRequestReviewThreadEventHandler
        extends WorkEventHandling<GitHubPullRequestReviewThreadEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitHubPullRequestReviewThreadEventHandler.class);

    private final ProcessingContextFactory contextFactory;
    private final GitHubPullRequestProcessor prProcessor;
    private final GitHubPullRequestReviewThreadProcessor threadProcessor;
    private final GitHubUserProcessor userProcessor;
    private final TransactionTemplate transactionTemplate;

    GitHubPullRequestReviewThreadEventHandler(
            ProcessingContextFactory contextFactory,
            GitHubPullRequestProcessor prProcessor,
            GitHubPullRequestReviewThreadProcessor threadProcessor,
            GitHubUserProcessor userProcessor,
            TransactionTemplate transactionTemplate) {
        this.contextFactory = contextFactory;
        this.prProcessor = prProcessor;
        this.threadProcessor = threadProcessor;
        this.userProcessor = userProcessor;
        this.transactionTemplate = transactionTemplate;
    }

    @Override
    public String tool() {
        return "github";
    }

    @Override
    public String eventName() {
        return "repository.pull_request_review_thread";
    }

    @Override
    protected Class<GitHubPullRequestReviewThreadEventDTO> payloadType() {
        return GitHubPullRequestReviewThreadEventDTO.class;
    }

    /** The payload's pull request carries review requests, which are dated by when Hephaestus received them. */
    @Override
    protected void handlePayload(Event delivery, GitHubPullRequestReviewThreadEventDTO event, EventSteps attempt) {
        transactionTemplate.executeWithoutResult(status -> {
            if (attempt.claim("github.review_thread.event")) handle(delivery, event);
        });
    }

    private void handle(Event delivery, GitHubPullRequestReviewThreadEventDTO event) {
        var threadDto = event.thread();
        var prDto = event.pullRequest();

        if (threadDto == null || prDto == null) {
            log.warn("Received pull_request_review_thread event with missing data: action={}", event.action());
            return;
        }

        log.debug(
                "Received pull_request_review_thread event: action={}, prNumber={}, nodeId={}, repoName={}",
                event.action(),
                prDto.number(),
                threadDto.nodeId(),
                event.repository() != null ? sanitizeForLog(event.repository().fullName()) : "unknown");

        ProcessingContext context = contextFactory
                .forWebhookEvent(delivery, event)
                .map(resolved -> resolved.withObservedAt(delivery.receivedAt()))
                .orElse(null);
        if (context == null) {
            return;
        }

        // Ensure PR exists
        var pullRequest = prProcessor.process(prDto, context);
        if (pullRequest == null) return;
        if (threadDto.getFirstCommentId() == null) {
            log.warn(
                    "Skipped pull_request_review_thread event: reason=noCommentsInThread, action={}, prNumber={}",
                    event.action(),
                    prDto.number());
            return;
        }

        // The sender resolved or reopened the thread, not the pull request. A listener tells Hephaestus's own change
        // from a person's by it. An event without a sender, or a context without its provider, names no actor, so the
        // listener takes it as a person's. An erased sender is such a person, who resolves the thread as nobody
        // (#6188).
        Long providerId = context.providerId();
        var senderDto = event.sender();
        User sender =
                senderDto == null || providerId == null || userProcessor.erased(providerId, senderDto.getDatabaseId())
                        ? null
                        : userProcessor.ensureExists(senderDto, providerId);
        context = context.withActorUserId(sender == null ? null : sender.getId());

        // Delegate thread state changes to processor
        switch (event.actionType()) {
            case GitHubEventAction.PullRequestReviewThread.RESOLVED -> {
                // The payload's top-level updated_at dates the act and orders it against the thread's other resolve and
                // unresolve events; a redelivery repeats it. The pull request's updated_at does not move on a
                // resolution, so it only stands in for the resolution time when the payload carries no date.
                Instant resolvedAt = event.updatedAt() != null
                        ? event.updatedAt()
                        : prDto.updatedAt() != null ? prDto.updatedAt() : Instant.now();
                threadProcessor.resolve(
                        pullRequest.getId(),
                        threadDto,
                        sender,
                        resolvedAt,
                        ProviderStateVersion.atStoredPrecision(event.updatedAt()),
                        context);
            }
            case GitHubEventAction.PullRequestReviewThread.UNRESOLVED -> {
                threadProcessor.unresolve(
                        pullRequest.getId(),
                        threadDto,
                        ProviderStateVersion.atStoredPrecision(event.updatedAt()),
                        context);
            }
            default ->
                log.debug(
                        "Skipped pull_request_review_thread event: reason=unhandledAction, action={}", event.action());
        }
    }
}
