package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.actions.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.actions.action.AgentActions;
import de.tum.cit.aet.hephaestus.actions.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.actions.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationSlackMessages;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationSlackReplies;
import de.tum.cit.aet.hephaestus.mentoring.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackCopyLocations;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel.SlackChannelActivation;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.onboarding.SlackOnboardingService;
import de.tum.cit.aet.hephaestus.workspaces.contract.LinkHosts;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import java.util.Map;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.ObjectMapper;

/** Builds the real consent adapter around the lifecycle fixture's Slack client and domain service. */
public final class SlackConsentTestSupport {
    private SlackConsentTestSupport() {}

    public static ActionAdapter adapter(
            SlackMessageService client, SlackChannelActivation activation, Workspaces workspaces, ObjectMapper mapper) {
        var beans = new StaticListableBeanFactory(Map.of("slack", client));
        return new SlackMessageContent(
                        beans.getBeanProvider(SlackMessageService.class),
                        mock(ConversationSlackReplies.class),
                        mock(ConversationSlackMessages.class),
                        new SlackMessageEnds(
                                mock(AgentActions.class),
                                mock(FeedbackCopyLocations.class),
                                mock(ConversationSlackMessages.class),
                                mock(ConversationTurnCompletion.class),
                                mapper),
                        mock(LinkHosts.class),
                        mapper,
                        workspaces,
                        EgressGuards.open(),
                        mock(SlackReplyRemoval.class),
                        beans.getBeanProvider(SlackOnboardingService.class),
                        mock(MessageTeams.class),
                        activation)
                .adapter(SlackMessageAdapter.CONSENT);
    }
}
