package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.dto.GitHubLabelDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.dto.GitHubLabelEventDTO;
import de.tum.cit.aet.hephaestus.context.sync.events.WorkEventHandling;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Handles GitHub label webhook events.
 */
@Component
public class GitHubLabelEventHandler extends WorkEventHandling<GitHubLabelEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitHubLabelEventHandler.class);

    private final ProcessingContextFactory contextFactory;
    private final GitHubLabelProcessor labelProcessor;

    GitHubLabelEventHandler(ProcessingContextFactory contextFactory, GitHubLabelProcessor labelProcessor) {
        this.contextFactory = contextFactory;
        this.labelProcessor = labelProcessor;
    }

    @Override
    public String tool() {
        return "github";
    }

    @Override
    public String eventName() {
        return "repository.label";
    }

    @Override
    protected Class<GitHubLabelEventDTO> payloadType() {
        return GitHubLabelEventDTO.class;
    }

    @Override
    protected void handlePayload(Event delivery, GitHubLabelEventDTO event, EventSteps attempt) {
        writeOnce(attempt, () -> handleEvent(delivery, event));
    }

    private void handleEvent(Event delivery, GitHubLabelEventDTO event) {
        @Nullable GitHubLabelDTO labelDto = event.label();

        if (labelDto == null) {
            log.warn("Received label event with missing data: action={}", event.action());
            return;
        }

        log.debug(
                "Received label event: action={}, labelName={}, repoName={}",
                event.action(),
                sanitizeForLog(labelDto.name()),
                event.repository() != null ? sanitizeForLog(event.repository().fullName()) : "unknown");

        ProcessingContext context =
                contextFactory.forWebhookEvent(delivery, event).orElse(null);
        if (context == null) {
            return;
        }

        if (event.actionType() == GitHubEventAction.Label.DELETED) {
            labelProcessor.delete(Objects.requireNonNull(context.repository()), labelDto, context);
        } else {
            labelProcessor.process(labelDto, Objects.requireNonNull(context.repository()), context);
        }
    }
}
