package de.tum.cit.aet.hephaestus.work.integrations.github.milestone;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.work.events.WorkEventHandling;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.work.integrations.github.milestone.dto.GitHubMilestoneDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.milestone.dto.GitHubMilestoneEventDTO;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Handles GitHub milestone webhook events.
 */
@Component
public class GitHubMilestoneEventHandler extends WorkEventHandling<GitHubMilestoneEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitHubMilestoneEventHandler.class);

    private final ProcessingContextFactory contextFactory;
    private final GitHubMilestoneProcessor milestoneProcessor;

    GitHubMilestoneEventHandler(ProcessingContextFactory contextFactory, GitHubMilestoneProcessor milestoneProcessor) {
        this.contextFactory = contextFactory;
        this.milestoneProcessor = milestoneProcessor;
    }

    @Override
    public String tool() {
        return "github";
    }

    @Override
    public String eventName() {
        return "repository.milestone";
    }

    @Override
    protected Class<GitHubMilestoneEventDTO> payloadType() {
        return GitHubMilestoneEventDTO.class;
    }

    @Override
    protected void handlePayload(Event delivery, GitHubMilestoneEventDTO event, EventSteps attempt) {
        writeOnce(attempt, () -> handleEvent(delivery, event));
    }

    private void handleEvent(Event delivery, GitHubMilestoneEventDTO event) {
        @Nullable GitHubMilestoneDTO milestoneDto = event.milestone();

        if (milestoneDto == null) {
            log.warn("Received milestone event with missing data: action={}", event.action());
            return;
        }

        log.debug(
                "Received milestone event: action={}, milestoneTitle={}, repoName={}",
                event.action(),
                sanitizeForLog(milestoneDto.title()),
                event.repository() != null ? sanitizeForLog(event.repository().fullName()) : "unknown");

        ProcessingContext context =
                contextFactory.forWebhookEvent(delivery, event).orElse(null);
        if (context == null) {
            return;
        }

        if (event.actionType() == GitHubEventAction.Milestone.DELETED) {
            milestoneProcessor.delete(
                    Objects.requireNonNull(context.repository()).getId(), milestoneDto.number(), context);
        } else {
            milestoneProcessor.process(milestoneDto, Objects.requireNonNull(context.repository()), null, context);
        }
    }
}
