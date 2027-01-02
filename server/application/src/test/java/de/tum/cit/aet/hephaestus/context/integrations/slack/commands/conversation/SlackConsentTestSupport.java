package de.tum.cit.aet.hephaestus.context.integrations.slack.commands.conversation;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.context.commands.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.context.commands.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelActivation;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringSwitchFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import java.util.List;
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
                        mock(SlackNoticeContent.class),
                        beans.getBeanProvider(SlackMessageService.class),
                        mock(SlackReplyRemovals.class),
                        mapper,
                        workspaces,
                        EgressGuards.open(),
                        mock(SlackReplyRemoval.class),
                        activation,
                        List.of(MentoringSwitchFixtures.allOn()))
                .adapter(SlackMessageAdapter.CONSENT);
    }
}
