package de.tum.cit.aet.hephaestus.work.integrations.github.issue;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubResource.Kind;
import de.tum.cit.aet.hephaestus.work.events.WorkEventHandling;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubTimeline;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubTimelineRecorder;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubWaitingEvents;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.dto.GitHubIssueEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.subissue.GitHubSubIssueSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Handles all GitHub issue webhook events.
 */
@Component
public class GitHubIssueEventHandler extends WorkEventHandling<GitHubIssueEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitHubIssueEventHandler.class);

    private final GitHubTimelineRecorder timelines;
    private final ProcessingContextFactory contextFactory;
    private final GitHubIssueProcessor issueProcessor;
    private final GitHubSubIssueSyncService subIssueSyncService;
    private final GitHubUserProcessor userProcessor;
    private final GitHubWaitingEvents waitingEvents;

    public GitHubIssueEventHandler(
            ProcessingContextFactory contextFactory,
            GitHubIssueProcessor issueProcessor,
            GitHubSubIssueSyncService subIssueSyncService,
            GitHubUserProcessor userProcessor,
            GitHubWaitingEvents waitingEvents,
            GitHubTimelineRecorder timelines) {
        this.contextFactory = contextFactory;
        this.issueProcessor = issueProcessor;
        this.subIssueSyncService = subIssueSyncService;
        this.userProcessor = userProcessor;
        this.waitingEvents = waitingEvents;
        this.timelines = timelines;
    }

    @Override
    public String tool() {
        return "github";
    }

    @Override
    public String eventName() {
        return "repository.issues";
    }

    @Override
    protected Class<GitHubIssueEventDTO> payloadType() {
        return GitHubIssueEventDTO.class;
    }

    @Override
    protected void handlePayload(Event delivery, GitHubIssueEventDTO event, EventSteps attempt) {
        var issue = event.issue();
        Long nativeId = issue == null ? null : issue.getDatabaseId();
        if (event.actionType() == GitHubEventAction.Issue.DELETED && nativeId != null)
            waitingEvents.end(delivery, Kind.ISSUE.withId(nativeId), attempt);
        writeOnce(attempt, () -> handleEvent(delivery, event));
    }

    private void handleEvent(Event delivery, GitHubIssueEventDTO event) {
        GitHubIssueDTO issueDto = event.issue();

        if (issueDto == null) {
            log.warn("Received issue event with missing data: action={}", event.action());
            return;
        }

        log.debug(
                "Received issue event: action={}, issueNumber={}, repoName={}",
                event.action(),
                issueDto.number(),
                event.repository() != null ? sanitizeForLog(event.repository().fullName()) : "unknown");

        ProcessingContext context =
                contextFactory.forWebhookEvent(delivery, event).orElse(null);
        if (context == null) {
            return;
        }

        User actor = null;
        Long providerId = context.providerId();
        if (event.sender() != null && providerId != null) {
            // A deletion stores nobody.
            actor = event.actionType() == GitHubEventAction.Issue.DELETED
                    ? userProcessor.stored(event.sender(), providerId).orElse(null)
                    : userProcessor.findOrCreate(event.sender(), providerId);
        }
        routeToProcessor(event, issueDto, context.withActorUserId(actor == null ? null : actor.getId()));
    }

    private void invalidateParentCompletion(@Nullable Issue issue) {
        if (issue != null && issue.getId() != null) {
            subIssueSyncService.invalidateParentCompletionOf(issue.getId());
        }
    }

    private void routeToProcessor(GitHubIssueEventDTO event, GitHubIssueDTO issueDto, ProcessingContext context) {
        switch (event.actionType()) {
            case GitHubEventAction.Issue.OPENED,
                    GitHubEventAction.Issue.EDITED,
                    GitHubEventAction.Issue.ASSIGNED,
                    GitHubEventAction.Issue.UNASSIGNED,
                    GitHubEventAction.Issue.MILESTONED,
                    GitHubEventAction.Issue.DEMILESTONED,
                    GitHubEventAction.Issue.PINNED,
                    GitHubEventAction.Issue.UNPINNED,
                    GitHubEventAction.Issue.LOCKED,
                    GitHubEventAction.Issue.UNLOCKED -> issueProcessor.process(issueDto, context);
            // A transfer moves the issue OUT of this repository. Upserting it here would recreate
            // the phantom the deletion sweep exists to retire.
            case GitHubEventAction.Issue.TRANSFERRED -> issueProcessor.processTransferred(issueDto, context);
            // A child's close or reopen moves its parent's rollup, which this payload does not
            // carry.
            case GitHubEventAction.Issue.CLOSED -> {
                Issue closed = issueProcessor.processClosed(issueDto, context);
                invalidateParentCompletion(closed);
                if (closed != null && issueDto.closedAt() != null) {
                    timelines.record(
                            closed,
                            GitHubTimeline.of(new GitHubTimeline.Closed(event.sender(), issueDto.closedAt())),
                            context);
                }
            }
            case GitHubEventAction.Issue.REOPENED ->
                invalidateParentCompletion(issueProcessor.processReopened(issueDto, context));
            case GitHubEventAction.Issue.DELETED -> issueProcessor.processDeleted(issueDto, context);
            case GitHubEventAction.Issue.LABELED -> {
                if (event.label() != null) {
                    issueProcessor.processLabeled(issueDto, event.label(), context);
                } else {
                    issueProcessor.process(issueDto, context);
                }
            }
            case GitHubEventAction.Issue.UNLABELED -> {
                if (event.label() != null) {
                    issueProcessor.processUnlabeled(issueDto, event.label(), context);
                } else {
                    issueProcessor.process(issueDto, context);
                }
            }
            case GitHubEventAction.Issue.TYPED -> issueProcessor.processTyped(issueDto, event.issueType(), context);
            case GitHubEventAction.Issue.UNTYPED -> issueProcessor.processUntyped(issueDto, context);
            // Unknown/unmapped actions SKIP rather than upsert. Falling through to process() would
            // silently re-create the issue if a future action means "removed". The explicit cases
            // above already cover every real upsert action, so the safe default is to ack and
            // ignore.
            default -> log.debug("Skipped issue event: reason=unhandledAction, action={}", event.action());
        }
    }
}
