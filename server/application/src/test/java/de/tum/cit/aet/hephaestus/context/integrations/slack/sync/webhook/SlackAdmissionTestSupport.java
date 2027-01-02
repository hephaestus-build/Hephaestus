package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentGate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelMembers;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import org.springframework.context.ApplicationContext;
import tools.jackson.databind.ObjectMapper;

/** Builds the real admission of Slack messages around the gates of a test. */
public final class SlackAdmissionTestSupport {
    private SlackAdmissionTestSupport() {}

    public static SlackMessageAdmission admission(
            ApplicationContext context,
            MessageTeams slack,
            SlackMonitoredChannelRepository channels,
            SlackChannelConsentGate consent,
            SlackParticipantConsentGate participants,
            boolean conversationIngestEnabled) {
        return new SlackMessageAdmission(
                context.getBean(ObjectMapper.class),
                context.getBean(SlackChannelMembers.class),
                slack,
                channels,
                context.getBean(SlackMessageRepository.class),
                context.getBean(SlackThreadRepository.class),
                consent,
                participants,
                conversationIngestEnabled);
    }
}
