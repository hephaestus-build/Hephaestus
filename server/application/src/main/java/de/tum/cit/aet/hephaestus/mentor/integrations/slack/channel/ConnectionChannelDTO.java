package de.tum.cit.aet.hephaestus.mentor.integrations.slack.channel;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackMonitoredChannel.ConsentState;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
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

        @NonNull SlackChannelReading state,

        @NonNull @Schema(description = "How far the consent for the channel is")
        SlackChannelConsent consent,

        @Nullable @Schema(description = "One sentence about the state; absent if the state says enough")
        String reason,

        @Nullable @Schema(description = "The last time that its messages were read")
        Instant updatedAt,

        @NonNull @Schema(description = "What an admin can do with the channel now")
        List<SlackChannelAction> can,

        @NonNull
        @Schema(description = "Send it back to end the channel. It changes when the consent is asked for again")
        String version) {

    /** @param active whether the connection still reads; nothing can be done with a channel of an ended one */
    static ConnectionChannelDTO from(SlackMonitoredChannel channel, boolean active) {
        var name = channel.getChannelName();
        var state = SlackChannelReading.of(channel);
        return new ConnectionChannelDTO(
                channel.getSlackChannelId(),
                Long.toString(channel.getId()),
                name == null || name.isBlank() ? channel.getSlackChannelId() : name,
                state,
                SlackChannelConsent.valueOf(channel.getConsentState().name()),
                // The stored error can repeat an answer of Slack, so it stays in the log of the sync.
                state != SlackChannelReading.FAILED
                        ? null
                        : channel.getConsentState() == ConsentState.FAILED
                                ? "Hephaestus could not start to read this channel. Check that it can post there."
                                : "Hephaestus could not read this channel in the last sync.",
                channel.getHistorySyncedAt(),
                active ? SlackChannelAction.of(channel.getConsentState()) : List.of(),
                version(channel));
    }

    /** The announcement belongs to one activation, so a channel that was activated again has another version. */
    static String version(SlackMonitoredChannel channel) {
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

    @Schema(name = "SlackChannelAction")
    public enum SlackChannelAction {
        /** Ask for the consent of the channel. */
        @JsonProperty("activate")
        ACTIVATE,
        @JsonProperty("pause")
        PAUSE,
        @JsonProperty("resume")
        RESUME,
        @JsonProperty("end")
        END;

        private static List<SlackChannelAction> of(ConsentState consent) {
            return switch (consent) {
                case PENDING, FAILED -> List.of(ACTIVATE, END);
                case ACTIVATING -> List.of(END);
                case ACTIVE -> List.of(PAUSE, END);
                case PAUSED -> List.of(RESUME, END);
                case REVOKED -> List.of();
            };
        }
    }
}
