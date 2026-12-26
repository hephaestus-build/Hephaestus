package de.tum.cit.aet.hephaestus.work.scm.github.issue;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubEventResources;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubEventType;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubWaitingEvents;
import de.tum.cit.aet.hephaestus.work.scm.github.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.work.scm.github.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.issue.dto.GitHubIssueEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.subissue.GitHubSubIssueSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.user.GitHubUserProcessor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Handles all GitHub issue webhook events.
 */
@Component
public class GitHubIssueEventHandler implements ProviderEventHandler<GitHubIssueEventDTO> {
    private static final EventTypeKey KEY =
            new EventTypeKey(IntegrationKind.GITHUB, "repository." + GitHubEventType.ISSUES.getValue());

    private static final Logger log = LoggerFactory.getLogger(GitHubIssueEventHandler.class);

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
            GitHubWaitingEvents waitingEvents) {
        this.contextFactory = contextFactory;
        this.issueProcessor = issueProcessor;
        this.subIssueSyncService = subIssueSyncService;
        this.userProcessor = userProcessor;
        this.waitingEvents = waitingEvents;
    }

    @Override
    public EventTypeKey key() {
        return KEY;
    }

    @Override
    public Class<GitHubIssueEventDTO> payloadType() {
        return GitHubIssueEventDTO.class;
    }

    @Override
    public void handle(GitHubIssueEventDTO event, EventAttempt attempt) {
        var issue = event.issue();
        Long nativeId = issue == null ? null : issue.getDatabaseId();
        if (event.actionType() == GitHubEventAction.Issue.DELETED && nativeId != null)
            waitingEvents.end(GitHubEventResources.issue(nativeId), attempt);
        attempt.once(() -> handleEvent(event));
    }

    private void handleEvent(GitHubIssueEventDTO event) {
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

        ProcessingContext context = contextFactory.forWebhookEvent(event).orElse(null);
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
            case GitHubEventAction.Issue.CLOSED ->
                invalidateParentCompletion(issueProcessor.processClosed(issueDto, context));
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
