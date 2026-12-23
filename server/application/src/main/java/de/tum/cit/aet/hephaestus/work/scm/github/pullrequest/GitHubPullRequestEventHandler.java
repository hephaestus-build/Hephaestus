package de.tum.cit.aet.hephaestus.work.scm.github.pullrequest;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubEventType;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.work.scm.github.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequest.dto.GitHubPullRequestEventDTO;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Handles all GitHub pull request webhook events.
 */
@Component
public class GitHubPullRequestEventHandler implements ProviderEventHandler<GitHubPullRequestEventDTO> {
    private static final EventTypeKey KEY =
            new EventTypeKey(IntegrationKind.GITHUB, "repository." + GitHubEventType.PULL_REQUEST.getValue());

    private static final Logger log = LoggerFactory.getLogger(GitHubPullRequestEventHandler.class);

    private final ProcessingContextFactory contextFactory;
    private final GitHubPullRequestProcessor prProcessor;
    private final GitHubPullRequestSyncService syncService;
    private final TransactionTemplate transactionTemplate;

    public GitHubPullRequestEventHandler(
            ProcessingContextFactory contextFactory,
            GitHubPullRequestProcessor prProcessor,
            GitHubPullRequestSyncService syncService,
            TransactionTemplate transactionTemplate) {
        this.contextFactory = contextFactory;
        this.prProcessor = prProcessor;
        this.syncService = syncService;
        this.transactionTemplate = transactionTemplate;
    }

    @Override
    public EventTypeKey key() {
        return KEY;
    }

    @Override
    public Class<GitHubPullRequestEventDTO> payloadType() {
        return GitHubPullRequestEventDTO.class;
    }

    /**
     * The event's own view is stored in the short transaction; then, for the actions that change what
     * only GraphQL carries, the pull request is read again outside it, so the GraphQL round trip holds
     * no database connection.
     */
    @Override
    public void handle(GitHubPullRequestEventDTO event, EventAttempt attempt) {
        ProcessingContext context = transactionTemplate.execute(
                status -> handleEventAndReturnContext(event, attempt.stored().receivedAt(), attempt));
        GitHubPullRequestDTO prDto = event.pullRequest();
        if (context != null && context.repository() != null && prDto != null && refreshesAfter(event.actionType())) {
            syncService.refreshPullRequest(context.scopeId(), context.repository(), prDto.number(), attempt);
        }
    }

    /** The actions after which the closing references, the rollup or the decision may have moved. */
    static boolean refreshesAfter(GitHubEventAction.PullRequest action) {
        return switch (action) {
            case OPENED, EDITED, SYNCHRONIZE, CLOSED, REOPENED -> true;
            default -> false;
        };
    }

    private @Nullable ProcessingContext handleEventAndReturnContext(
            GitHubPullRequestEventDTO event, Instant arrivedAt, EventAttempt attempt) {
        GitHubPullRequestDTO prDto = event.pullRequest();

        if (prDto == null) {
            log.warn("Received pull_request event with missing data: action={}", event.action());
            return null;
        }

        log.debug(
                "Received pull_request event: action={}, prNumber={}, repoName={}",
                event.action(),
                prDto.number(),
                event.repository() != null ? sanitizeForLog(event.repository().fullName()) : "unknown");

        ProcessingContext context = contextFactory
                .forWebhookEvent(event)
                .map(resolved -> resolved.withObservedAt(arrivedAt))
                .orElse(null);
        if (context == null) {
            return null;
        }

        if (attempt.claim("github.pull_request.event")) routeToProcessor(event, prDto, context);
        return context;
    }

    private void routeToProcessor(
            GitHubPullRequestEventDTO event, GitHubPullRequestDTO prDto, ProcessingContext context) {
        switch (event.actionType()) {
            case GitHubEventAction.PullRequest.OPENED,
                    GitHubEventAction.PullRequest.EDITED,
                    GitHubEventAction.PullRequest.ASSIGNED,
                    GitHubEventAction.PullRequest.UNASSIGNED,
                    GitHubEventAction.PullRequest.MILESTONED,
                    GitHubEventAction.PullRequest.DEMILESTONED,
                    GitHubEventAction.PullRequest.AUTO_MERGE_ENABLED,
                    GitHubEventAction.PullRequest.AUTO_MERGE_DISABLED,
                    GitHubEventAction.PullRequest.REVIEW_REQUEST_REMOVED,
                    GitHubEventAction.PullRequest.ENQUEUED,
                    GitHubEventAction.PullRequest.DEQUEUED,
                    GitHubEventAction.PullRequest.REVIEW_REQUESTED -> prProcessor.process(prDto, context);
            case GitHubEventAction.PullRequest.REOPENED -> prProcessor.processReopened(prDto, context);
            case GitHubEventAction.PullRequest.CLOSED -> prProcessor.processClosed(prDto, context);
            case GitHubEventAction.PullRequest.READY_FOR_REVIEW -> prProcessor.processReadyForReview(prDto, context);
            case GitHubEventAction.PullRequest.CONVERTED_TO_DRAFT ->
                prProcessor.processConvertedToDraft(prDto, context);
            case GitHubEventAction.PullRequest.SYNCHRONIZE ->
                prProcessor.processSynchronize(prDto, event.before(), context);
            case GitHubEventAction.PullRequest.LABELED -> {
                if (event.label() != null) {
                    prProcessor.processLabeled(prDto, event.label(), context);
                } else {
                    prProcessor.process(prDto, context);
                }
            }
            case GitHubEventAction.PullRequest.UNLABELED -> {
                if (event.label() != null) {
                    prProcessor.processUnlabeled(prDto, event.label(), context);
                } else {
                    prProcessor.process(prDto, context);
                }
            }
            default -> {
                log.debug("Skipped pull_request event: reason=unhandledAction, action={}", event.action());
                prProcessor.process(prDto, context);
            }
        }
    }
}
