package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureReplyRecord;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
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
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationContext;
import tools.jackson.databind.ObjectMapper;

/** Builds the real adapter of the Slack replies around a test's own answers to a delete. */
public final class SlackPostTestSupport {
    private SlackPostTestSupport() {}

    public static ActionAdapter deleting(ApplicationContext context, SlackReplyDeletion slack) {
        var beans = new StaticListableBeanFactory(Map.of("deletion", slack));
        var client = beans.getBeanProvider(SlackMessageService.class);
        return new SlackMessageContent(
                        client,
                        context.getBean(ConversationSlackReplies.class),
                        context.getBean(ConversationSlackMessages.class),
                        new SlackMessageEnds(
                                mock(AgentActions.class),
                                mock(FeedbackCopyLocations.class),
                                context.getBean(ConversationSlackMessages.class),
                                context.getBean(ConversationTurnCompletion.class),
                                context.getBean(ObjectMapper.class)),
                        context.getBean(LinkHosts.class),
                        context.getBean(ObjectMapper.class),
                        context.getBean(Workspaces.class),
                        EgressGuards.open(),
                        new SlackReplyRemoval(
                                beans.getBeanProvider(SlackReplyDeletion.class),
                                client,
                                context.getBean(MessageTeams.class),
                                context.getBean(ErasureReplyRecord.class),
                                context.getBean(MeterRegistry.class)),
                        beans.getBeanProvider(SlackOnboardingService.class),
                        mock(MessageTeams.class),
                        mock(SlackChannelActivation.class))
                .adapter(SlackMessageAdapter.POST);
    }
}
