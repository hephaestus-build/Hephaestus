package de.tum.cit.aet.hephaestus.integration.scm.github.pullrequestreviewthread;

import static de.tum.cit.aet.hephaestus.core.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.integration.core.ProviderStateVersion;
import de.tum.cit.aet.hephaestus.integration.core.consumer.DeliveryInbox;
import de.tum.cit.aet.hephaestus.integration.core.handler.AbstractIntegrationMessageHandler;
import de.tum.cit.aet.hephaestus.integration.core.handler.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.integration.scm.github.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.integration.scm.github.common.GitHubEventType;
import de.tum.cit.aet.hephaestus.integration.scm.github.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.integration.scm.github.pullrequest.GitHubPullRequestProcessor;
import de.tum.cit.aet.hephaestus.integration.scm.github.pullrequestreviewthread.dto.GitHubPullRequestReviewThreadEventDTO;
import de.tum.cit.aet.hephaestus.integration.scm.github.user.GitHubUserProcessor;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Handles GitHub pull_request_review_thread webhook events.
 */
@Component
public class GitHubPullRequestReviewThreadMessageHandler
        extends AbstractIntegrationMessageHandler<GitHubPullRequestReviewThreadEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitHubPullRequestReviewThreadMessageHandler.class);

    private final ProcessingContextFactory contextFactory;
    private final GitHubPullRequestProcessor prProcessor;
    private final GitHubPullRequestReviewThreadProcessor threadProcessor;
    private final GitHubUserProcessor userProcessor;
    private final TransactionTemplate transactionTemplate;

    GitHubPullRequestReviewThreadMessageHandler(
            ProcessingContextFactory contextFactory,
            GitHubPullRequestProcessor prProcessor,
            GitHubPullRequestReviewThreadProcessor threadProcessor,
            GitHubUserProcessor userProcessor,
            EventPayloadDeserializer deserializer,
            TransactionTemplate transactionTemplate) {
        super(
                IntegrationKind.GITHUB,
                "repository." + GitHubEventType.PULL_REQUEST_REVIEW_THREAD.getValue(),
                GitHubPullRequestReviewThreadEventDTO.class,
                deserializer,
                transactionTemplate);
        this.contextFactory = contextFactory;
        this.prProcessor = prProcessor;
        this.threadProcessor = threadProcessor;
        this.userProcessor = userProcessor;
        this.transactionTemplate = transactionTemplate;
    }

    /** The payload's pull request carries review requests, which are dated by when Hephaestus received them. */
    @Override
    protected void dispatchEvent(GitHubPullRequestReviewThreadEventDTO event, Instant arrivedAt) {
        transactionTemplate.executeWithoutResult(status -> {
            if (DeliveryInbox.claim("github.review_thread.event")) handle(event, arrivedAt);
        });
    }

    @Override
    protected void handleEvent(GitHubPullRequestReviewThreadEventDTO event) {
        handle(event, Instant.now());
    }

    private void handle(GitHubPullRequestReviewThreadEventDTO event, Instant arrivedAt) {
        var threadDto = event.thread();
        var prDto = event.pullRequest();

        if (threadDto == null || prDto == null) {
            log.warn("Received pull_request_review_thread event with missing data: action={}", event.action());
            return;
        }

        // Thread ID is the first comment's database ID (see
        // GitHubPullRequestReviewCommentSyncService)
        Long threadId = threadDto.getFirstCommentId();

        log.debug(
                "Received pull_request_review_thread event: action={}, prNumber={}, threadId={}, repoName={}",
                event.action(),
                prDto.number(),
                threadId,
                event.repository() != null ? sanitizeForLog(event.repository().fullName()) : "unknown");

        ProcessingContext context = contextFactory
                .forWebhookEvent(event)
                .map(resolved -> resolved.withObservedAt(arrivedAt))
                .orElse(null);
        if (context == null) {
            return;
        }

        // Ensure PR exists
        prProcessor.process(prDto, context);

        // The sender resolved or reopened the thread, not the pull request. A listener tells Hephaestus's own change
        // from a person's by it. An event without a sender, or a context without its provider, names no actor, so the
        // listener takes it as a person's. An erased sender is such a person, who resolves the thread as nobody
        // (#6188).
        Long providerId = context.providerId();
        var senderDto = event.sender();
        User sender = senderDto == null
                        || providerId == null
                        || userProcessor.erased(providerId, senderDto.getDatabaseId())
                ? null
                : userProcessor.ensureExists(senderDto, providerId);
        context = context.withActorUserId(sender == null ? null : sender.getId());

        // Delegate thread state changes to processor
        switch (event.actionType()) {
            case GitHubEventAction.PullRequestReviewThread.RESOLVED -> {
                // Thread ID is derived from the first comment. If no comments exist, we cannot
                // process.
                if (threadId == null) {
                    log.warn(
                            "Skipped pull_request_review_thread event: reason=noCommentsInThread, action={}, prNumber={}, repoName={}",
                            event.action(),
                            prDto.number(),
                            event.repository() != null
                                    ? sanitizeForLog(event.repository().fullName())
                                    : "unknown");
                    return;
                }
                // The payload's top-level updated_at dates the act and orders it against the thread's other resolve and
                // unresolve events; a redelivery repeats it. The pull request's updated_at does not move on a
                // resolution, so it only stands in for the resolution time when the payload carries no date.
                Instant resolvedAt = event.updatedAt() != null
                        ? event.updatedAt()
                        : prDto.updatedAt() != null ? prDto.updatedAt() : Instant.now();
                threadProcessor.resolve(
                        threadId,
                        threadDto.nodeId(),
                        sender,
                        resolvedAt,
                        ProviderStateVersion.atStoredPrecision(event.updatedAt()),
                        context);
            }
            case GitHubEventAction.PullRequestReviewThread.UNRESOLVED -> {
                // Thread ID is derived from the first comment. If no comments exist, we cannot
                // process.
                if (threadId == null) {
                    log.warn(
                            "Skipped pull_request_review_thread event: reason=noCommentsInThread, action={}, prNumber={}, repoName={}",
                            event.action(),
                            prDto.number(),
                            event.repository() != null
                                    ? sanitizeForLog(event.repository().fullName())
                                    : "unknown");
                    return;
                }
                threadProcessor.unresolve(
                        threadId,
                        threadDto.nodeId(),
                        ProviderStateVersion.atStoredPrecision(event.updatedAt()),
                        context);
            }
            default ->
                log.debug(
                        "Skipped pull_request_review_thread event: reason=unhandledAction, action={}", event.action());
        }
    }
}
