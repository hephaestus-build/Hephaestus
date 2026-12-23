package de.tum.cit.aet.hephaestus.work.scm.gitlab.issue;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabEventType;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabEventAction;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabWebhookContextResolver;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issue.dto.GitLabIssueEventDTO;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Handles GitLab issue webhook events.
 * <p>
 * Processes both {@code event_type: "issue"} and {@code event_type: "confidential_issue"} payloads.
 * Both arrive on the same event subject ({@code object_kind: "issue"}).
 * <p>
 * Confidential issue events are not ingested — an event whose current {@code confidential} flag is set is
 * not (re)stored. In addition, a public → confidential flip purges any snapshot mirrored while the issue
 * was still public via {@link GitLabIssueProcessor#purgeConfidential} (soft-delete tombstone), so a stale
 * public copy of now-restricted data does not linger.
 * <p>
 * Routes to {@link GitLabIssueProcessor} based on the action:
 * <ul>
 *   <li>{@code open} / {@code update} → {@link GitLabIssueProcessor#process}</li>
 *   <li>{@code close} → {@link GitLabIssueProcessor#processClosed}</li>
 *   <li>{@code reopen} → {@link GitLabIssueProcessor#processReopened}</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabIssueEventHandler implements ProviderEventHandler<GitLabIssueEventDTO> {
    private static final EventTypeKey KEY = new EventTypeKey(IntegrationKind.GITLAB, GitLabEventType.ISSUE.getValue());

    private static final Logger log = LoggerFactory.getLogger(GitLabIssueEventHandler.class);

    private final GitLabIssueProcessor issueProcessor;
    private final GitLabWebhookContextResolver contextResolver;

    GitLabIssueEventHandler(GitLabIssueProcessor issueProcessor, GitLabWebhookContextResolver contextResolver) {
        this.issueProcessor = issueProcessor;
        this.contextResolver = contextResolver;
    }

    @Override
    public EventTypeKey key() {
        return KEY;
    }

    @Override
    public Class<GitLabIssueEventDTO> payloadType() {
        return GitLabIssueEventDTO.class;
    }

    @Override
    public void handle(GitLabIssueEventDTO event, EventAttempt attempt) {
        attempt.once(() -> handleEvent(event));
    }

    private void handleEvent(GitLabIssueEventDTO event) {
        if (event.objectAttributes() == null) {
            log.warn("Received issue event with missing object_attributes");
            return;
        }

        if (event.project() == null) {
            log.warn("Received issue event with missing project data");
            return;
        }

        String projectPath = event.project().pathWithNamespace();
        if (projectPath == null || projectPath.isBlank()) {
            log.warn("Received issue event with missing project path");
            return;
        }
        String safeProjectPath = Objects.requireNonNullElse(sanitizeForLog(projectPath), "<unknown>");
        GitLabEventAction action = event.actionType();

        ProcessingContext context = contextResolver.resolve(projectPath, action.getValue(), "issue");
        if (context == null) {
            return;
        }

        // Confidential issues are never (re)ingested. But an issue that flips public → confidential
        // must also have any snapshot we mirrored while it was public purged — otherwise a stale
        // public copy of now-restricted data lingers. Resolve the context first so we know the
        // repository, then tombstone.
        if (event.isConfidential()) {
            log.debug(
                    "Confidential issue event: purging any public snapshot, iid={}",
                    event.objectAttributes().iid());
            issueProcessor.purgeConfidential(event, context);
            return;
        }

        log.info(
                "Processing issue event: projectPath={}, iid={}, action={}",
                safeProjectPath,
                event.objectAttributes().iid(),
                action);

        switch (action) {
            case OPEN -> issueProcessor.process(event, context);
            // GitLab uses UPDATE for title, label and due-date edits; its diff distinguishes them.
            case UPDATE -> issueProcessor.processUpdated(event, context);
            case CLOSE -> issueProcessor.processClosed(event, context);
            case REOPEN -> issueProcessor.processReopened(event, context);
            default -> log.debug("Unhandled issue action: projectPath={}, action={}", safeProjectPath, action);
        }
    }
}
