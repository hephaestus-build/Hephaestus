package de.tum.cit.aet.hephaestus.context.integrations.slack.declaration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelLifecycleService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.actions.conversation.SlackConversationDmMessageHandler;
import de.tum.cit.aet.hephaestus.context.integrations.slack.actions.conversation.SlackConversationService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.actions.events.SlackChannelJoinNoticeHandler;
import de.tum.cit.aet.hephaestus.context.integrations.slack.actions.events.SlackMemberJoinedChannelEventHandler;
import de.tum.cit.aet.hephaestus.context.integrations.slack.actions.onboarding.SlackAppHomeOpenedEventHandler;
import de.tum.cit.aet.hephaestus.context.integrations.slack.actions.onboarding.SlackAppHomeService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection.SlackAppUninstalledEventHandler;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection.SlackBotTokenRevocationService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection.SlackTokensRevokedEventHandler;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events.SlackChannelMemberService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events.SlackIngestService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook.SlackChannelMessageHandler;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook.SlackMessageAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook.SlackQuestions;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class SlackManifestTemplateTest extends BaseUnitTest {

    private static final Path MANIFEST = Path.of("..", "..", "docs", "admin", "slack-app-manifest-template.yml");

    @Test
    void manifestUsesAgentViewEventsNotLegacyAssistantViewEvents() throws Exception {
        String manifest = Files.readString(MANIFEST, StandardCharsets.UTF_8);

        assertThat(manifest)
                .contains("agent_view:")
                .contains("agent_description:")
                .contains("- app_home_opened")
                .doesNotContain("- agent_session_stopped")
                .contains("- reactions:write", "- reactions:read", "- files:read", "- im:write")
                .doesNotContain("- assistant:write")
                .doesNotContain("app_context_changed")
                .contains("- message.im")
                .doesNotContain("- message.app_home")
                .doesNotContain("assistant_view:")
                .doesNotContain("assistant_thread_started")
                .doesNotContain("assistant_thread_context_changed")
                .doesNotContain("latest pull request")
                .doesNotContain("most recent pull request")
                .contains("Which practices does our team follow?");
    }

    /**
     * Slack shows the app's description and agent description before anyone writes to it, so both say that
     * Hephaestus is an AI mentor, which discloses that it is AI. "AI assistant" is a generic label and a retired
     * product term.
     */
    @Test
    void manifestDescribesHephaestusAsAnAiMentor() throws Exception {
        String manifest = Files.readString(MANIFEST, StandardCharsets.UTF_8);

        assertThat(manifest)
                .contains("  description: Hephaestus is an AI mentor. Ask about your team's practices in Slack.")
                .contains("    agent_description: Hephaestus is an AI mentor. Ask about your team's ways of working")
                .contains("Direct messages continue your private conversation in Hephaestus.")
                .doesNotContainIgnoringCase("assistant");
    }

    /**
     * The manifest's {@code bot_events} list and the registered inbox handlers must describe the same event set:
     * a subscribed event with no handler is silently dropped traffic; a handler for an unsubscribed event is dead
     * code that "works" in tests and never fires in production. The handled set is derived from the REAL handler
     * classes (their {@code EventTypeKey}), so adding either side without the other fails here.
     *
     * <p>Mapping quirk (see {@code SlackSubjectKeyDeriver.eventType}): the manifest subscribes message events per
     * surface — {@code message.channels}/{@code message.groups} both arrive as handler event type {@code message},
     * and {@code message.im} arrives as {@code message_im}.
     */
    @Test
    void manifestBotEventsMatchTheRegisteredHandlersExactly() throws Exception {
        Set<String> handled = handlerEventTypes();
        // handler event type -> manifest subscriptions
        Set<String> expectedManifestEvents = new LinkedHashSet<>();
        for (String eventType : handled) {
            switch (eventType) {
                case "message" -> expectedManifestEvents.addAll(List.of("message.channels", "message.groups"));
                case "message_im" -> expectedManifestEvents.add("message.im");
                default -> expectedManifestEvents.add(eventType);
            }
        }

        assertThat(manifestBotEvents()).containsExactlyInAnyOrderElementsOf(expectedManifestEvents);
    }

    private static Set<String> handlerEventTypes() {
        SlackChannelLifecycleService lifecycle = mock(SlackChannelLifecycleService.class);
        SlackBotTokenRevocationService botTokenRevocation = mock(SlackBotTokenRevocationService.class);
        var channels = new SlackChannelEventsConfiguration();
        List<EventHandler> handlers = List.of(
                new SlackChannelMessageHandler(mock(SlackIngestService.class), mock(SlackQuestions.class)),
                new SlackConversationDmMessageHandler(
                        mock(SlackConversationService.class),
                        mock(StoredEvents.class),
                        JsonMapper.builder().build(),
                        mock(SlackQuestions.class)),
                new SlackAppHomeOpenedEventHandler(mock(SlackAppHomeService.class)),
                new SlackMemberJoinedChannelEventHandler(mock(SlackChannelJoinNoticeHandler.class)),
                new SlackAppUninstalledEventHandler(botTokenRevocation),
                new SlackTokensRevokedEventHandler(botTokenRevocation),
                channels.slackChannelLeft(lifecycle),
                channels.slackGroupLeft(lifecycle),
                channels.slackChannelArchive(lifecycle),
                channels.slackGroupArchive(lifecycle),
                channels.slackChannelDeleted(lifecycle),
                channels.slackGroupDeleted(lifecycle),
                channels.slackChannelRename(lifecycle),
                channels.slackGroupRename(lifecycle),
                channels.slackMemberLeft(mock(SlackChannelMemberService.class)));
        Set<String> names =
                handlers.stream().map(EventHandler::eventName).collect(Collectors.toCollection(LinkedHashSet::new));
        var admission = mock(SlackMessageAdmission.class);
        List.of(
                        channels.slackReactionAdded(admission),
                        channels.slackReactionRemoved(admission),
                        channels.slackFileShared(admission),
                        channels.slackFileUnshared(admission),
                        channels.slackFileChanged(admission),
                        channels.slackFileDeleted(admission),
                        channels.slackUserChanged(admission))
                .forEach(event -> names.add(event.onlyEvent()));
        return names;
    }

    /** String-anchored parse of the {@code bot_events:} block (indented {@code - <event>} lines until dedent). */
    private static List<String> manifestBotEvents() throws Exception {
        String manifest = Files.readString(MANIFEST, StandardCharsets.UTF_8);
        int start = manifest.indexOf("bot_events:");
        assertThat(start).as("manifest declares a bot_events block").isPositive();
        return manifest.substring(start + "bot_events:".length())
                .lines()
                .dropWhile(String::isBlank) // the remainder of the "bot_events:" line itself
                .takeWhile(line -> line.stripLeading().startsWith("- "))
                .map(line -> line.strip().substring(2).strip())
                .toList();
    }
}
