package de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections.Source;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "A channel that a Slack connection includes, also one that is paused or waits for consent")
public record ConnectionChannelDTO(
        @NonNull @Schema(description = "ID of the channel in Slack")
        String nativeId,

        @NonNull @Schema(description = "ID of the channel in Hephaestus")
        String channelId,

        @NonNull @Schema(description = "Name of the channel, or its ID if Slack did not give the name")
        String name,

        @NonNull ProviderReference reference,

        @NonNull SlackChannelReading state,

        @NonNull @Schema(description = "How far the consent for the channel is")
        SlackChannelConsent consent,

        @Nullable @Schema(description = "When the channel was told that Hephaestus reads it; absent before that")
        Instant consentAnnouncedAt,

        @Nullable @Schema(description = "One sentence about the state; absent if the state says enough")
        String reason,

        @Nullable
        @Schema(
                description =
                        "Why a paused channel is paused. Absent in another state, and for a pause from before reasons were recorded")
        SlackChannelPauseReason pauseReason,

        @Schema(
                description = "Whether the channel is archived in Slack. A restored channel stays paused",
                requiredMode = Schema.RequiredMode.REQUIRED)
        boolean archived,

        @NonNull
        @Schema(description = "Whether the channel was told that everyone who can open it can read its threads")
        SlackReadersNoticeState readersNotice,

        @Nullable
        @Schema(description = "When that notice was posted. Before that, only people who wrote in a thread can read it")
        Instant readersNoticeAt,

        @Nullable @Schema(description = "The last time that its messages were read")
        Instant updatedAt,

        @NonNull @Schema(description = "What an admin can do with the channel now")
        List<SlackChannelAction> can,

        @NonNull
        @Schema(description = "Send it back to end the channel. It changes when the consent is asked for again")
        String version) {

    /** @param source the connection of the channel; nothing can be done with a channel of an ended one */
    public static ConnectionChannelDTO from(SlackMonitoredChannel channel, Source source) {
        boolean active = source.state() == ConnectionState.ACTIVE;
        var name = channel.getChannelName();
        var state = SlackChannelReading.of(channel);
        var notice = SlackReadersNoticeState.of(channel);
        return new ConnectionChannelDTO(
                channel.getSlackChannelId(),
                Long.toString(channel.getId()),
                name == null || name.isBlank() ? channel.getSlackChannelId() : name,
                active ? reference(channel, source) : ProviderReference.UNAVAILABLE,
                state,
                SlackChannelConsent.valueOf(channel.getConsentState().name()),
                channel.getConsentAnnouncedAt(),
                // The stored error can repeat an answer of Slack, so it stays in the log of the sync.
                state != SlackChannelReading.FAILED
                        ? null
                        : channel.getConsentState() == ConsentState.FAILED
                                ? "Hephaestus could not start to read this channel. Check that it can post there."
                                : "Hephaestus could not read this channel in the last sync.",
                SlackChannelPauseReason.of(channel.getPauseReason()),
                channel.getArchivedAt() != null,
                notice,
                channel.getReadersNoticeAt(),
                channel.getHistorySyncedAt(),
                active ? SlackChannelAction.of(channel.getConsentState(), notice) : List.of(),
                version(channel));
    }

    /** An old import can name no connection, and then nothing proves that a link leads to this channel. */
    private static ProviderReference reference(SlackMonitoredChannel channel, Source source) {
        return Objects.equals(channel.getConnectionId(), source.connectionId())
                        && channel.getSlackTeamId().equals(source.providerAccountId())
                ? ProviderReference.Origin.connection(source.connectionId(), source.kind(), null)
                        .channel(channel.getSlackChannelId(), channel.getChannelName())
                : ProviderReference.UNAVAILABLE;
    }

    /** The announcement belongs to one activation, so a channel that was activated again has another version. */
    public static String version(SlackMonitoredChannel channel) {
        return channel.getId() + "." + channel.getConsentAnnouncementId();
    }

    @Schema(name = "SlackChannelReading")
    public enum SlackChannelReading {
        /** It is read only after consent. */
        @JsonProperty("waiting")
        WAITING,
        /** Its first complete read is not finished. */
        @JsonProperty("importing")
        IMPORTING,
        @JsonProperty("reading")
        READING,
        @JsonProperty("paused")
        PAUSED,
        @JsonProperty("failed")
        FAILED;

        private static SlackChannelReading of(SlackMonitoredChannel channel) {
            return switch (channel.getConsentState()) {
                case PENDING, ACTIVATING -> WAITING;
                case FAILED -> FAILED;
                case PAUSED, REVOKED -> PAUSED;
                case ACTIVE -> {
                    if (channel.getLastSyncError() != null) yield FAILED;
                    yield channel.getHistorySyncedAt() == null ? IMPORTING : READING;
                }
            };
        }
    }

    @Schema(name = "SlackChannelConsent")
    public enum SlackChannelConsent {
        @JsonProperty("pending")
        PENDING,
        @JsonProperty("activating")
        ACTIVATING,
        @JsonProperty("active")
        ACTIVE,
        @JsonProperty("paused")
        PAUSED,
        @JsonProperty("revoked")
        REVOKED,
        @JsonProperty("failed")
        FAILED
    }

    @Schema(name = "SlackChannelPauseReason")
    public enum SlackChannelPauseReason {
        @JsonProperty("admin")
        ADMIN,
        @JsonProperty("archived")
        ARCHIVED,
        @JsonProperty("app_removed")
        APP_REMOVED,
        /** Slack does not find the channel anymore. */
        @JsonProperty("not_found")
        NOT_FOUND;

        private static @Nullable SlackChannelPauseReason of(SlackMonitoredChannel.@Nullable PauseReason reason) {
            return reason == null ? null : valueOf(reason.name());
        }
    }

    @Schema(name = "SlackReadersNoticeState")
    public enum SlackReadersNoticeState {
        @JsonProperty("not_posted")
        NOT_POSTED,
        /** Asked for, and Slack did not confirm it yet. */
        @JsonProperty("posting")
        POSTING,
        @JsonProperty("posted")
        POSTED,
        /** An admin can ask again. */
        @JsonProperty("failed")
        FAILED;

        private static SlackReadersNoticeState of(SlackMonitoredChannel channel) {
            if (channel.getReadersNoticeAt() != null) return POSTED;
            if (channel.getReadersNoticeRequestId() != null) return POSTING;
            return channel.isReadersNoticeFailed() ? FAILED : NOT_POSTED;
        }
    }

    @Schema(name = "SlackChannelAction")
    public enum SlackChannelAction {
        /** Tell the channel that everyone who can open it can read its threads. */
        @JsonProperty("post_readers_notice")
        POST_READERS_NOTICE,
        /** Ask for the consent of the channel. */
        @JsonProperty("activate")
        ACTIVATE,
        @JsonProperty("pause")
        PAUSE,
        @JsonProperty("resume")
        RESUME,
        @JsonProperty("end")
        END;

        private static List<SlackChannelAction> of(ConsentState consent, SlackReadersNoticeState notice) {
            return switch (consent) {
                case PENDING, FAILED -> List.of(ACTIVATE, END);
                case ACTIVATING -> List.of(END);
                case ACTIVE ->
                    notice == SlackReadersNoticeState.NOT_POSTED || notice == SlackReadersNoticeState.FAILED
                            ? List.of(PAUSE, POST_READERS_NOTICE, END)
                            : List.of(PAUSE, END);
                case PAUSED -> List.of(RESUME, END);
                case REVOKED -> List.of();
            };
        }
    }
}
