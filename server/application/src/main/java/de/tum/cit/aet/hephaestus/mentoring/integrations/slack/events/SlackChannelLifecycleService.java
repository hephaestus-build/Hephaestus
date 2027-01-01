package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel.SlackChannelConsentService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel.PauseReason;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * Decision logic for Slack channel-lifecycle events (the bot removed, a channel archived/deleted/renamed),
 * keeping {@code consent_state} and channel metadata in step with Slack-side reality.
 *
 * <p>{@code channel_unarchive}/{@code group_unarchive} are deliberately NOT subscribed: resuming monitoring is a
 * decision only a workspace admin may make through the consent control plane, never an automatic reaction to the
 * channel becoming available again.
 *
 * <p>Every method is workspace-resolution-first and best-effort: an unresolved {@code team_id} (no Slack connection
 * that the event applies to) or a missing/blank channel id is a silent no-op, matching the guard-first
 * {@code *ForPlatformEvent} wrappers on {@link SlackChannelConsentService}. Nothing here ever throws back into
 * the inbox consumer.
 */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackChannelLifecycleService {

    private final MessageTeams teams;
    private final MessageHistory history;
    private final SlackChannelConsentService consentService;

    public SlackChannelLifecycleService(
            MessageTeams teams, MessageHistory history, SlackChannelConsentService consentService) {
        this.teams = teams;
        this.history = history;
        this.consentService = consentService;
    }

    /**
     * {@code channel_left} / {@code group_left}: Slack fires this for the app's own membership. Once the bot is no
     * longer in the channel it stops receiving messages, so an {@code ACTIVE} channel must pause — otherwise the
     * admin UI keeps reporting "monitoring on" for a channel nothing is being read from.
     */
    public void onBotRemoved(Receiver receiver, String teamId, JsonNode event, EventSteps attempt) {
        withChannel(
                active(receiver, teamId),
                event,
                (workspaceId, channelId) -> consentService.pauseForPlatformEvent(
                        workspaceId,
                        channelId,
                        occurredAt(event),
                        PauseReason.APP_REMOVED,
                        "bot removed from channel",
                        attempt));
    }

    /** {@code channel_archive} / {@code group_archive}: an archived channel receives no further messages. */
    public void onArchived(Receiver receiver, String teamId, JsonNode event, EventSteps attempt) {
        withChannel(
                active(receiver, teamId),
                event,
                (workspaceId, channelId) -> consentService.pauseForPlatformEvent(
                        workspaceId, channelId, occurredAt(event), PauseReason.ARCHIVED, "channel archived", attempt));
    }

    /**
     * {@code channel_deleted}: the channel and its data are gone on Slack's side, so erase our copy too rather than
     * leave a zombie allow-list row and lingering thread-aggregate PII. The data of a removed app is stored until its
     * erasure date, so a deletion that Slack sent before the removal erases it too.
     */
    public void onDeleted(Receiver receiver, String teamId, JsonNode event, Instant erasedAt, EventSteps attempt) {
        withChannel(
                history.findStored(receiver.workspaceId()).stream()
                        .filter(team -> team.teamId().equals(teamId) && team.connectionId() == receiver.connectionId())
                        .map(team -> team.workspaceId())
                        .findFirst(),
                event,
                (workspaceId, channelId) -> consentService.revokeForPlatformEvent(
                        workspaceId, channelId, erasedAt, "channel deleted in Slack", attempt));
    }

    /**
     * {@code channel_rename} / {@code group_rename}: heal the stale {@code channel_name} so the admin UI and audit
     * trail do not show a name Slack no longer uses. Not a consent transition.
     */
    public void onRenamed(Receiver receiver, String teamId, JsonNode event, EventSteps attempt) {
        Optional<Long> workspaceId = active(receiver, teamId);
        if (workspaceId.isEmpty()) {
            return;
        }
        JsonNode channel = event.path("channel");
        String id = channel.isObject() ? channel.path("id").asString("") : channel.asString("");
        String name = channel.isObject() ? channel.path("name").asString("") : "";
        if (id.isBlank()) {
            return;
        }
        consentService.renameChannel(workspaceId.get(), id, name, attempt);
    }

    @FunctionalInterface
    private interface ChannelAction {
        void apply(long workspaceId, String channelId);
    }

    private Optional<Long> active(Receiver receiver, String teamId) {
        return teams.findActive(receiver.workspaceId())
                .filter(team ->
                        team.teamId().equals(teamId) && team.connection().connectionId() == receiver.connectionId())
                .map(team -> receiver.workspaceId());
    }

    private void withChannel(Optional<Long> workspaceId, JsonNode event, ChannelAction action) {
        if (workspaceId.isEmpty()) {
            return;
        }
        String id = channelId(event);
        if (id.isBlank()) {
            return;
        }
        action.apply(workspaceId.get(), id);
    }

    private static @Nullable Instant occurredAt(JsonNode event) {
        return SlackTs.toInstant(event.path("event_ts").asString(""));
    }

    /**
     * Defensively read the channel id off {@code event.channel}: a plain string for {@code channel_left} /
     * {@code group_left} / {@code channel_archive} / {@code group_archive} / {@code channel_unarchive} /
     * {@code channel_deleted}, or an object ({@code {id, name, created}}) for {@code channel_rename} /
     * {@code group_rename}.
     */
    private static String channelId(JsonNode event) {
        JsonNode channel = event.path("channel");
        if (channel.isObject()) {
            return channel.path("id").asString("");
        }
        return channel.asString("");
    }
}
