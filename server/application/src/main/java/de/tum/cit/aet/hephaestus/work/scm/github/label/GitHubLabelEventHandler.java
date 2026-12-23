package de.tum.cit.aet.hephaestus.work.scm.github.label;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubEventType;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubEventAction;
import de.tum.cit.aet.hephaestus.work.scm.github.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.work.scm.github.label.dto.GitHubLabelDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.label.dto.GitHubLabelEventDTO;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Handles GitHub label webhook events.
 */
@Component
public class GitHubLabelEventHandler implements ProviderEventHandler<GitHubLabelEventDTO> {
    private static final EventTypeKey KEY =
            new EventTypeKey(IntegrationKind.GITHUB, "repository." + GitHubEventType.LABEL.getValue());

    private static final Logger log = LoggerFactory.getLogger(GitHubLabelEventHandler.class);

    private final ProcessingContextFactory contextFactory;
    private final GitHubLabelProcessor labelProcessor;

    GitHubLabelEventHandler(ProcessingContextFactory contextFactory, GitHubLabelProcessor labelProcessor) {
        this.contextFactory = contextFactory;
        this.labelProcessor = labelProcessor;
    }

    @Override
    public EventTypeKey key() {
        return KEY;
    }

    @Override
    public Class<GitHubLabelEventDTO> payloadType() {
        return GitHubLabelEventDTO.class;
    }

    @Override
    public void handle(GitHubLabelEventDTO event, EventAttempt attempt) {
        attempt.once(() -> handleEvent(event));
    }

    private void handleEvent(GitHubLabelEventDTO event) {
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

        ProcessingContext context = contextFactory.forWebhookEvent(event).orElse(null);
        if (context == null) {
            return;
        }

        if (event.actionType() == GitHubEventAction.Label.DELETED) {
            labelProcessor.deleteByNativeId(Objects.requireNonNull(labelDto.id()), context);
        } else {
            labelProcessor.process(labelDto, Objects.requireNonNull(context.repository()), context);
        }
    }
}
