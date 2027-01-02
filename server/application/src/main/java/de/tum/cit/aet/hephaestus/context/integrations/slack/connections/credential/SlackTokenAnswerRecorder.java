package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.CredentialObservations;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** Tells Connection whether Slack accepts a token, and publishes the end of a token. */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
class SlackTokenAnswerRecorder implements SlackTokenAnswers {

    private final CredentialObservations observations;
    private final ApplicationEventPublisher events;

    SlackTokenAnswerRecorder(CredentialObservations observations, ApplicationEventPublisher events) {
        this.observations = observations;
        this.events = events;
    }

    @Override
    public void answered(long workspaceId, String token, SlackTokenAnswer answer) {
        if (answer == SlackTokenAnswer.OTHER) return;
        observations.observe(IntegrationKind.SLACK, workspaceId, token, answer != SlackTokenAnswer.ACCEPTED, () -> {
            // After the record, because only a server with the removal takes the event, and its executor can be full.
            if (answer == SlackTokenAnswer.ENDED)
                events.publishEvent(new SlackTokenEndedEvent(workspaceId, new BearerToken(token, null)));
        });
    }
}
