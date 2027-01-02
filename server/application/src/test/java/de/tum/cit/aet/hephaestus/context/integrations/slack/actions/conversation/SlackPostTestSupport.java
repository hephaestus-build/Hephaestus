package de.tum.cit.aet.hephaestus.context.integrations.slack.actions.conversation;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.actions.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionAdapter;
import de.tum.cit.aet.hephaestus.context.actions.outbox.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelActivation;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringSwitchFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureReplyRecord;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackReplyDeletion;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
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
                        mock(SlackNoticeContent.class),
                        client,
                        context.getBean(SlackReplyRemovals.class),
                        context.getBean(ObjectMapper.class),
                        context.getBean(Workspaces.class),
                        EgressGuards.open(),
                        new SlackReplyRemoval(
                                beans.getBeanProvider(SlackReplyDeletion.class),
                                context.getBean(ErasureReplyRecord.class),
                                context.getBean(MeterRegistry.class)),
                        mock(SlackChannelActivation.class),
                        List.of(MentoringSwitchFixtures.allOn()),
                        context.getBean(MessageTeams.class))
                .adapter(SlackMessageAdapter.REMOVE);
    }
}
