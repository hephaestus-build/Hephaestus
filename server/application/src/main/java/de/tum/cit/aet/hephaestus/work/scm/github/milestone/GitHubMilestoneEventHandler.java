package de.tum.cit.aet.hephaestus.work.scm.github.milestone;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubEventType;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.work.scm.github.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.work.scm.github.milestone.dto.GitHubMilestoneDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.milestone.dto.GitHubMilestoneEventDTO;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Handles GitHub milestone webhook events.
 */
@Component
public class GitHubMilestoneEventHandler implements ProviderEventHandler<GitHubMilestoneEventDTO> {
    private static final EventTypeKey KEY =
            new EventTypeKey(IntegrationKind.GITHUB, "repository." + GitHubEventType.MILESTONE.getValue());

    private static final Logger log = LoggerFactory.getLogger(GitHubMilestoneEventHandler.class);

    private final ProcessingContextFactory contextFactory;
    private final GitHubMilestoneProcessor milestoneProcessor;

    GitHubMilestoneEventHandler(ProcessingContextFactory contextFactory, GitHubMilestoneProcessor milestoneProcessor) {
        this.contextFactory = contextFactory;
        this.milestoneProcessor = milestoneProcessor;
    }

    @Override
    public EventTypeKey key() {
        return KEY;
    }

    @Override
    public Class<GitHubMilestoneEventDTO> payloadType() {
        return GitHubMilestoneEventDTO.class;
    }

    @Override
    public void handle(GitHubMilestoneEventDTO event, EventAttempt attempt) {
        attempt.once(() -> handleEvent(event));
    }

    private void handleEvent(GitHubMilestoneEventDTO event) {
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

        ProcessingContext context = contextFactory.forWebhookEvent(event).orElse(null);
        if (context == null) {
            return;
        }

        if (event.actionType() == GitHubEventAction.Milestone.DELETED) {
            milestoneProcessor.delete(Objects.requireNonNull(milestoneDto.id()), context);
        } else {
            milestoneProcessor.process(milestoneDto, Objects.requireNonNull(context.repository()), null, context);
        }
    }
}
