package de.tum.cit.aet.hephaestus.work.scm.gitlab.repository;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabEventType;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.repository.dto.GitLabProjectEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabEventInterceptor;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabRouteWrites;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * The handler for GitLab project events ({@code project_create}, {@code project_destroy}, {@code project_rename},
 * {@code project_transfer} and {@code project_update}), normalized to the "project" event key by the webhook receiver.
 *
 * <p>{@link GitLabEventInterceptor} does the work before this handler runs, through {@link GitLabRouteWrites}: it
 * stores the project as GitLab reports it to the connection and adjusts the workspace's monitor. A destroy event can
 * also close public activity when a separate, unauthenticated project lookup confirms loss of public access.
 * This handler exists so the dispatcher routes the event to admission.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabProjectEventHandler implements ProviderEventHandler<GitLabProjectEventDTO> {
    private static final EventTypeKey KEY =
            new EventTypeKey(IntegrationKind.GITLAB, GitLabEventType.PROJECT.getValue());

    private static final Logger log = LoggerFactory.getLogger(GitLabProjectEventHandler.class);

    @Override
    public EventTypeKey key() {
        return KEY;
    }

    @Override
    public Class<GitLabProjectEventDTO> payloadType() {
        return GitLabProjectEventDTO.class;
    }

    @Override
    public void handle(GitLabProjectEventDTO event, EventAttempt attempt) {
        attempt.once(() -> handleEvent(event));
    }

    private void handleEvent(GitLabProjectEventDTO event) {
        if (GitLabEventInterceptor.current().isEmpty()) {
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
