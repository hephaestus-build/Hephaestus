package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.repository;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.repository.dto.GitLabProjectEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabEventHandling;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabEventPreparation;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabRouteWrites;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * The handler for GitLab project events ({@code project_create}, {@code project_destroy}, {@code project_rename},
 * {@code project_transfer} and {@code project_update}), normalized to the "project" event key by the webhook receiver.
 *
 * <p>The inherited {@link GitLabEventHandling#handle} calls {@link GitLabEventPreparation} before it reads the
 * payload into the DTO. Through {@link GitLabRouteWrites}, preparation stores the project that GitLab reports to
 * the connection and adjusts the workspace's monitor. A destroy event can also end the project's public standing when a
 * separate, unauthenticated project lookup confirms loss of public access.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabProjectEventHandler extends GitLabEventHandling<GitLabProjectEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitLabProjectEventHandler.class);

    @Override
    public String tool() {
        return "gitlab";
    }

    @Override
    public String eventName() {
        return "project";
    }

    @Override
    protected Class<GitLabProjectEventDTO> payloadType() {
        return GitLabProjectEventDTO.class;
    }

    @Override
    protected void handlePayload(Event delivery, GitLabProjectEventDTO event, EventSteps attempt) {
        writeOnce(attempt, () -> handleEvent(event));
    }

    private void handleEvent(GitLabProjectEventDTO event) {
        if (GitLabEventPreparation.current().isEmpty()) {
            log.warn("Skipped project event: reason=noAdmittedRoute, projectId={}", event.projectId());
            return;
        }
        log.debug(
                "Handled project event through admission: eventName={}, path={}, projectId={}",
                event.eventName(),
                sanitizeForLog(event.pathWithNamespace()),
                event.projectId());
    }
}
