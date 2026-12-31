package de.tum.cit.aet.hephaestus.work.integrations.github.subissue;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.work.events.WorkEventHandling;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.GitHubIssueProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.Issue;
import de.tum.cit.aet.hephaestus.work.integrations.github.subissue.dto.GitHubSubIssuesEventDTO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Handles GitHub sub_issues webhook events.
 */
@Component
public class GitHubSubIssuesEventHandler extends WorkEventHandling<GitHubSubIssuesEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitHubSubIssuesEventHandler.class);

    private final ProcessingContextFactory contextFactory;
    private final GitHubIssueProcessor issueProcessor;
    private final GitHubSubIssueSyncService subIssueSyncService;

    GitHubSubIssuesEventHandler(
            ProcessingContextFactory contextFactory,
            GitHubIssueProcessor issueProcessor,
            GitHubSubIssueSyncService subIssueSyncService) {
        this.contextFactory = contextFactory;
        this.issueProcessor = issueProcessor;
        this.subIssueSyncService = subIssueSyncService;
    }

    @Override
    public String tool() {
        return "github";
    }

    @Override
    public String eventName() {
        return "repository.sub_issues";
    }

    @Override
    protected Class<GitHubSubIssuesEventDTO> payloadType() {
        return GitHubSubIssuesEventDTO.class;
    }

    @Override
    protected void handlePayload(Event delivery, GitHubSubIssuesEventDTO event, EventSteps attempt) {
        writeOnce(attempt, () -> handleEvent(delivery, event));
    }

    private void handleEvent(Event delivery, GitHubSubIssuesEventDTO event) {
        var subIssueDto = event.subIssue();
        var parentIssueDto = event.parentIssue();

        if (subIssueDto == null || parentIssueDto == null) {
            log.warn("Received sub_issues event with missing data: action={}", event.action());
            return;
        }

        log.debug(
                "Received sub_issues event: action={}, parentIssueNumber={}, subIssueNumber={}, repoName={}",
                event.action(),
                parentIssueDto.number(),
                subIssueDto.number(),
                event.repository() != null ? sanitizeForLog(event.repository().fullName()) : "unknown");

        ProcessingContext context =
                contextFactory.forWebhookEvent(delivery, event).orElse(null);
        if (context == null) {
            return;
        }

        // The relationship is keyed by the stored rows, whose ids are not GitHub's.
        GitHubEventAction.SubIssue action = event.actionType();
        Long parentIssueId = contextFactory
                .forRelatedIssue(context, event.parentIssueRepo(), event.action())
                .map(issueContext -> issueProcessor.process(parentIssueDto, issueContext))
                .map(Issue::getId)
                .orElse(null);
        Long subIssueId = contextFactory
                .forRelatedIssue(context, event.subIssueRepo(), event.action())
                .map(issueContext -> issueProcessor.process(subIssueDto, issueContext))
                .map(Issue::getId)
                .orElse(null);
        if (subIssueId == null || parentIssueId == null) {
            log.debug("Skipped sub_issues event: reason=issueNotStored, action={}", event.action());
            return;
        }

        // The payload's parent carries GitHub's own rollup after the change; a payload without one
        // makes the aggregate unknown until the next authoritative sync.
        if (action.isAdded()) {
            subIssueSyncService.processSubIssueEvent(
                    subIssueId, parentIssueId, true, parentIssueDto.subIssuesSummary(), context);
        } else if (action.isRemoved()) {
            subIssueSyncService.processSubIssueEvent(
                    subIssueId, parentIssueId, false, parentIssueDto.subIssuesSummary(), context);
        } else {
            log.debug("Skipped sub_issues event: reason=unhandledAction, action={}", event.action());
        }
    }
}
