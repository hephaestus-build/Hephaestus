package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabEventAction;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWebhookContextResolver;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.dto.GitLabMilestoneDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.dto.GitLabMilestoneEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabEventHandling;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Handles GitLab milestone webhook events.
 * <p>
 * Routes to {@link GitLabMilestoneProcessor} based on the action:
 * <ul>
 *   <li>{@code create} / {@code update} / {@code close} / {@code reopen} &rarr;
 *       {@link GitLabMilestoneProcessor#process} (state is encoded in the DTO)</li>
 * </ul>
 * <p>
 * GitLab does not send a webhook when a milestone is deleted — stale milestones
 * are cleaned up by the GraphQL sync service's stale removal logic.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabMilestoneEventHandler extends GitLabEventHandling<GitLabMilestoneEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitLabMilestoneEventHandler.class);

    private final GitLabMilestoneProcessor milestoneProcessor;
    private final GitLabWebhookContextResolver contextResolver;

    GitLabMilestoneEventHandler(
            GitLabMilestoneProcessor milestoneProcessor, GitLabWebhookContextResolver contextResolver) {
        this.milestoneProcessor = milestoneProcessor;
        this.contextResolver = contextResolver;
    }

    @Override
    public String tool() {
        return "gitlab";
    }

    @Override
    public String eventName() {
        return "milestone";
    }

    @Override
    protected Class<GitLabMilestoneEventDTO> payloadType() {
        return GitLabMilestoneEventDTO.class;
    }

    @Override
    protected void handlePayload(Event delivery, GitLabMilestoneEventDTO event, EventSteps attempt) {
        writeOnce(attempt, () -> handleEvent(event));
    }

    private void handleEvent(GitLabMilestoneEventDTO event) {
        if (event.objectAttributes() == null) {
            log.warn("Received milestone event with missing object_attributes");
            return;
        }

        if (event.project() == null) {
            log.warn("Received milestone event with missing project data");
            return;
        }

        String projectPath = event.project().pathWithNamespace();
        if (projectPath == null || projectPath.isBlank()) {
            log.warn("Received milestone event with missing project path");
            return;
        }
        String safeProjectPath = Objects.requireNonNullElse(sanitizeForLog(projectPath), "<unknown>");
        GitLabEventAction action = event.actionType();

        log.info(
                "Processing milestone event: projectPath={}, iid={}, action={}",
                safeProjectPath,
                event.objectAttributes().iid(),
                action);

        ProcessingContext context = contextResolver
                .contextFor(projectPath, action.getValue(), "milestone")
                .orElse(null);
        if (context == null) {
            return;
        }

        GitLabMilestoneDTO dto = GitLabMilestoneDTO.fromWebhookEvent(event);
        if (dto == null) {
            log.warn("Failed to create milestone DTO from webhook event: projectPath={}", safeProjectPath);
            return;
        }

        milestoneProcessor.process(dto, context.project().getServerId(), context.project(), null);
    }
}
