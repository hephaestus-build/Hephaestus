package de.tum.cit.aet.hephaestus.connections.provider.slack.credential;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReadabilityConfiguration;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackTokenAnswer;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackTokenAnswers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;

/**
 * Records a refused token as a problem of the connection, and publishes the end of a token. This is best effort: the
 * next answer about the same token brings it again.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
class SlackTokenAnswerRecorder implements SlackTokenAnswers {

    private static final Logger log = LoggerFactory.getLogger(SlackTokenAnswerRecorder.class);

    private final ConnectionProblemRecorder connectionProblemRecorder;
    private final ApplicationEventPublisher events;
    private final TaskExecutor recorder;

    SlackTokenAnswerRecorder(
            ConnectionProblemRecorder connectionProblemRecorder,
            ApplicationEventPublisher events,
            @Qualifier(CredentialReadabilityConfiguration.EXECUTOR) TaskExecutor recorder) {
        this.connectionProblemRecorder = connectionProblemRecorder;
        this.events = events;
        this.recorder = recorder;
    }

    @Override
    public void answered(long workspaceId, String token, SlackTokenAnswer answer) {
        if (answer == SlackTokenAnswer.OTHER) return;
        recorder.execute(() -> {
            try {
                connectionProblemRecorder.observeCredential(
                        IntegrationKind.SLACK, workspaceId, token, answer != SlackTokenAnswer.ACCEPTED);
                // Last, because only a server with the removal takes the event, and its executor can be full.
                if (answer == SlackTokenAnswer.ENDED)
                    events.publishEvent(new SlackTokenEndedEvent(workspaceId, new BearerToken(token, null)));
            } catch (RuntimeException e) {
                log.warn(
                        "Could not record or check what Slack answered about a bot token: workspaceId={}, error={}",
                        workspaceId,
                        e.getClass().getSimpleName());
            }
        });
    }
}
