package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel.PauseReason;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Admin control-plane view of one allow-listed Slack channel: its discovery identity and its current consent state.
 * This is the surface the webapp activation panel lists, activates, pauses, revokes, and audits.
 */
@Schema(description = "An allow-listed Slack channel with its consent state")
@JsonInclude(JsonInclude.Include.ALWAYS)
public record SlackMonitoredChannelDTO(
        @NonNull
        @Schema(
                description = "Internal allow-list row id",
                type = "string",
                pattern = "^[1-9][0-9]*$",
                requiredMode = Schema.RequiredMode.REQUIRED)
        String id,

        @NonNull @Schema(description = "ID of the Slack workspace that the channel belongs to")
        String slackTeamId,

        @NonNull @Schema(description = "Slack channel id (stable C…/G… id; the natural key)")
        String slackChannelId,

        @NonNull @Schema(description = "Current per-channel consent lifecycle state")
        ConsentState consentState,

        @Schema(
                description =
                        "Why a paused channel is paused. Null in another state, and for a pause from before reasons were recorded, which an admin ends like every pause")
        @Nullable
        PauseReason pauseReason,

        @Schema(description = "Whether the channel is archived in Slack. A restored channel stays paused")
        boolean archived,

        @Schema(description = "When the in-channel consent announcement was posted (stamped on first activation)")
        @Nullable
        Instant consentAnnouncedAt,

        @NonNull
        @Schema(description = "Whether the channel was told that everyone who can open it can read its threads")
        ReadersNotice readersNotice,

        @Schema(
                description =
                        "When that notice was posted. Before that, only people who wrote in a thread can read it.")
        @Nullable
        Instant readersNoticeAt,

        @NonNull @Schema(description = "When the channel was first discovered / allow-listed")
        Instant createdAt,

        @NonNull ProviderReference reference) {
    /** POSTING: asked for, and Slack did not confirm it yet. FAILED: an admin can ask again. */
    @Schema(enumAsRef = true)
    public enum ReadersNotice {
        NOT_POSTED,
        POSTING,
        POSTED,
        FAILED;

        static ReadersNotice of(SlackMonitoredChannel channel) {
            if (channel.getReadersNoticeAt() != null) return POSTED;
            if (channel.getReadersNoticeRequestId() != null) return POSTING;
            return channel.isReadersNoticeFailed() ? FAILED : NOT_POSTED;
        }
    }

    public static SlackMonitoredChannelDTO from(SlackMonitoredChannel channel, @Nullable MessageTeam team) {
        ProviderReference reference = ProviderReference.UNAVAILABLE;
        if (team != null
                && team.workspaceId() == channel.getWorkspaceId()
                && !team.teamId().isBlank()
                && Long.valueOf(team.connection().connectionId()).equals(channel.getConnectionId())
                && team.teamId().equals(channel.getSlackTeamId())) {
            var origin = ProviderReference.Origin.connection(
                    team.connection().connectionId(), team.connection().kind(), null);
            reference = origin.channel(channel.getSlackChannelId(), channel.getChannelName());
        }
        return new SlackMonitoredChannelDTO(
                channel.getId().toString(),
                channel.getSlackTeamId(),
                channel.getSlackChannelId(),
                channel.getConsentState(),
                channel.getPauseReason(),
                channel.getArchivedAt() != null,
                channel.getConsentAnnouncedAt(),
                ReadersNotice.of(channel),
                channel.getReadersNoticeAt(),
                channel.getCreatedAt(),
                reference);
    }
}
