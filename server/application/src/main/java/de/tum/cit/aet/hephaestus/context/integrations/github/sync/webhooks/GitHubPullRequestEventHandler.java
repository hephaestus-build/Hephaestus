package de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubDeliveries;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubTimeline;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubTimelineRecorder;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubWebhookEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.dto.GitHubPullRequestEventDTO;
import de.tum.cit.aet.hephaestus.context.sync.events.WorkEventHandling;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Handles all GitHub pull request webhook events.
 */
@Component
@ConditionalOnServerRole
public class GitHubPullRequestEventHandler extends WorkEventHandling<GitHubPullRequestEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitHubPullRequestEventHandler.class);

    private final GitHubTimelineRecorder timelines;
    private final ProcessingContextFactory contextFactory;
    private final GitHubDeliveries deliveries;
    private final GitHubPullRequestProcessor prProcessor;
    private final GitHubPullRequestSyncService syncService;
    private final TransactionTemplate transactionTemplate;

    public GitHubPullRequestEventHandler(
            ProcessingContextFactory contextFactory,
            GitHubPullRequestProcessor prProcessor,
            GitHubPullRequestSyncService syncService,
            TransactionTemplate transactionTemplate,
            GitHubTimelineRecorder timelines,
            GitHubDeliveries deliveries) {
        this.contextFactory = contextFactory;
        this.deliveries = deliveries;
        this.prProcessor = prProcessor;
        this.syncService = syncService;
        this.transactionTemplate = transactionTemplate;
        this.timelines = timelines;
    }

    @Override
    public String tool() {
        return "github";
    }

    @Override
    public String eventName() {
        return "repository.pull_request";
    }

    @Override
    protected Class<GitHubPullRequestEventDTO> payloadType() {
        return GitHubPullRequestEventDTO.class;
    }

    /**
     * The event's own view is stored in the short transaction; then, for the actions that change what
     * only GraphQL carries, the pull request is read again outside it, so the GraphQL round trip holds
     * no database connection.
     */
    @Override
    protected void handlePayload(Event delivery, GitHubPullRequestEventDTO event, EventSteps attempt) {
        ProcessingContext context =
                transactionTemplate.execute(status -> handleEventAndReturnContext(delivery, event, attempt));
        GitHubPullRequestDTO prDto = event.pullRequest();
        if (context != null && context.repository() != null && prDto != null && refreshesAfter(event.actionType())) {
            syncService.refreshPullRequest(context.scopeId(), context.repository(), prDto.number(), attempt);
        }
        if (context != null && context.repository() != null) deliveries.pull(delivery, event, attempt);
    }

    /** The actions after which the closing references, the rollup or the decision may have moved. */
    static boolean refreshesAfter(GitHubEventAction.PullRequest action) {
        return switch (action) {
            case OPENED, EDITED, SYNCHRONIZE, CLOSED, REOPENED -> true;
            default -> false;
        };
    }

    private @Nullable ProcessingContext handleEventAndReturnContext(
            Event delivery, GitHubPullRequestEventDTO event, EventSteps attempt) {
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
                .forWebhookEvent(delivery, event)
                .map(resolved -> resolved.withObservedAt(delivery.receivedAt()))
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
            case GitHubEventAction.PullRequest.EDITED ->
                prProcessor.processEdited(prDto, GitHubWebhookEvent.editedFields(event.changes()), context);
            case GitHubEventAction.PullRequest.OPENED,
                    GitHubEventAction.PullRequest.ASSIGNED,
                    GitHubEventAction.PullRequest.UNASSIGNED,
                    GitHubEventAction.PullRequest.MILESTONED,
                    GitHubEventAction.PullRequest.DEMILESTONED,
                    GitHubEventAction.PullRequest.AUTO_MERGE_ENABLED,
                    GitHubEventAction.PullRequest.AUTO_MERGE_DISABLED,
                    GitHubEventAction.PullRequest.ENQUEUED,
                    GitHubEventAction.PullRequest.DEQUEUED -> prProcessor.process(prDto, context);
            case GitHubEventAction.PullRequest.REVIEW_REQUESTED ->
                recordAct(prProcessor.process(prDto, context), requested(event, prDto), context);
            case GitHubEventAction.PullRequest.REVIEW_REQUEST_REMOVED ->
                recordAct(prProcessor.process(prDto, context), requestRemoved(event, prDto), context);
            case GitHubEventAction.PullRequest.REOPENED -> prProcessor.processReopened(prDto, context);
            case GitHubEventAction.PullRequest.CLOSED ->
                recordAct(prProcessor.processClosed(prDto, context), closed(event, prDto), context);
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

    private void recordAct(@Nullable PullRequest stored, GitHubTimeline.@Nullable Act act, ProcessingContext context) {
        if (stored != null && act != null) {
            timelines.record(stored, GitHubTimeline.of(act), context);
        }
    }

    private static GitHubTimeline.@Nullable Act closed(GitHubPullRequestEventDTO event, GitHubPullRequestDTO prDto) {
        return prDto.closedAt() == null ? null : new GitHubTimeline.Closed(event.sender(), prDto.closedAt());
    }

    /** The webhook dates the request only by the pull request's own update. */
    private static GitHubTimeline.@Nullable Act requested(GitHubPullRequestEventDTO event, GitHubPullRequestDTO prDto) {
        var team = event.requestedTeam();
        return prDto.updatedAt() == null
                ? null
                : new GitHubTimeline.Requested(
                        event.requestedReviewer(), team == null ? null : team.id(), event.sender(), prDto.updatedAt());
    }

    private static GitHubTimeline.@Nullable Act requestRemoved(
            GitHubPullRequestEventDTO event, GitHubPullRequestDTO prDto) {
        var team = event.requestedTeam();
        return prDto.updatedAt() == null
                ? null
                : new GitHubTimeline.RequestRemoved(
                        event.requestedReviewer(), team == null ? null : team.id(), event.sender(), prDto.updatedAt());
    }
}
