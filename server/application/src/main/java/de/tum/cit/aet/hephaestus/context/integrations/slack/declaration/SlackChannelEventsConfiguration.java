package de.tum.cit.aet.hephaestus.context.integrations.slack.declaration;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelLifecycleService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events.SlackChannelMemberService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook.SlackEventHandler;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook.SlackMessageAdmission;
import de.tum.cit.aet.hephaestus.context.sync.inbox.PayloadParsingException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.time.Instant;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JsonNode;

/**
 * What Slack says about a channel itself. Slack names the same event {@code channel_…} for a public channel and
 * {@code group_…} for a private one.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
class SlackChannelEventsConfiguration {

    /** These events only remove stored access or invalidate details, all within the receipt transaction. */
    record Change(String onlyEvent, SlackMessageAdmission admission) implements EventAdmission {
        @Override
        public String tool() {
            return "slack";
        }

        @Override
        public Duration lockWait() {
            return admission.lockWait();
        }

        @Override
        public Answer receive(Event event) {
            return admission.receive(event);
        }
    }

    @Bean
    Change slackReactionAdded(SlackMessageAdmission admission) {
        return new Change("reaction_added", admission);
    }

    @Bean
    Change slackReactionRemoved(SlackMessageAdmission admission) {
        return new Change("reaction_removed", admission);
    }

    @Bean
    Change slackFileShared(SlackMessageAdmission admission) {
        return new Change("file_shared", admission);
    }

    @Bean
    Change slackFileUnshared(SlackMessageAdmission admission) {
        return new Change("file_unshared", admission);
    }

    @Bean
    Change slackFileDeleted(SlackMessageAdmission admission) {
        return new Change("file_deleted", admission);
    }

    @Bean
    Change slackFileChanged(SlackMessageAdmission admission) {
        return new Change("file_change", admission);
    }

    @Bean
    Change slackUserChanged(SlackMessageAdmission admission) {
        return new Change("user_change", admission);
    }

    /** The bot was removed from the channel, so nothing is read from it any more: {@code ACTIVE → PAUSED}. */
    @Bean
    SlackEventHandler slackChannelLeft(SlackChannelLifecycleService channels) {
        return left("channel_left", channels);
    }

    @Bean
    SlackEventHandler slackGroupLeft(SlackChannelLifecycleService channels) {
        return left("group_left", channels);
    }

    @Bean
    SlackEventHandler slackChannelArchive(SlackChannelLifecycleService channels) {
        return archived("channel_archive", channels);
    }

    @Bean
    SlackEventHandler slackGroupArchive(SlackChannelLifecycleService channels) {
        return archived("group_archive", channels);
    }

    @Bean
    SlackEventHandler slackChannelDeleted(SlackChannelLifecycleService channels) {
        return deleted("channel_deleted", channels);
    }

    @Bean
    SlackEventHandler slackGroupDeleted(SlackChannelLifecycleService channels) {
        return deleted("group_deleted", channels);
    }

    @Bean
    SlackEventHandler slackMemberLeft(SlackChannelMemberService members) {
        return new SlackEventHandler(
                "member_left_channel",
                (receiver, team, root, attempt) -> members.onLeft(receiver, team, root.path("event")));
    }

    /** Corrects the stored name, so the admin pages and the audit trail show the present one. No consent changes. */
    @Bean
    SlackEventHandler slackChannelRename(SlackChannelLifecycleService channels) {
        return renamed("channel_rename", channels);
    }

    @Bean
    SlackEventHandler slackGroupRename(SlackChannelLifecycleService channels) {
        return renamed("group_rename", channels);
    }

    private static SlackEventHandler left(String eventType, SlackChannelLifecycleService channels) {
        return new SlackEventHandler(
                eventType,
                (receiver, team, root, attempt) -> channels.onBotRemoved(receiver, team, root.path("event"), attempt));
    }

    private static SlackEventHandler archived(String eventType, SlackChannelLifecycleService channels) {
        return new SlackEventHandler(
                eventType,
                (receiver, team, root, attempt) -> channels.onArchived(receiver, team, root.path("event"), attempt));
    }

    private static SlackEventHandler deleted(String eventType, SlackChannelLifecycleService channels) {
        return new SlackEventHandler(
                eventType,
                (receiver, team, root, attempt) ->
                        channels.onDeleted(receiver, team, root.path("event"), deletedAt(root), attempt));
    }

    private static SlackEventHandler renamed(String eventType, SlackChannelLifecycleService channels) {
        return new SlackEventHandler(
                eventType,
                (receiver, team, root, attempt) -> channels.onRenamed(receiver, team, root.path("event"), attempt));
    }

    private static Instant deletedAt(JsonNode root) {
        Instant deleted = SlackTs.toInstant(root.path("event").path("event_ts").asString(""));
        if (deleted != null) return deleted;
        long seconds = root.path("event_time").asLong(0);
        if (seconds <= 0 || seconds > Instant.MAX.getEpochSecond())
            throw new PayloadParsingException("Slack channel deletion has no valid event time");
        return Instant.ofEpochSecond(seconds);
    }
}
