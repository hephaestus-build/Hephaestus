package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import de.tum.cit.aet.hephaestus.delivery.action.SlackMessageAdapter;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackMessages;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackReplies;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyLocations;
import de.tum.cit.aet.hephaestus.mentor.slack.channel.SlackChannelActivation;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentor.slack.onboarding.SlackOnboardingService;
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
                        mock(AgentActions.class),
                        mock(FeedbackCopyLocations.class),
                        beans.getBeanProvider(SlackMessageService.class),
                        mock(ConversationSlackReplies.class),
                        mock(ConversationSlackMessages.class),
                        mock(ConversationTurnCompletion.class),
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
