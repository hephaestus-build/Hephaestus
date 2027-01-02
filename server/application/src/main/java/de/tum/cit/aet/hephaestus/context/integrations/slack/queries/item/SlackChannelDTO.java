package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(name = "SlackChannel", description = "A channel that Hephaestus reads and in which you can read threads")
public record SlackChannelDTO(
        @NonNull String id,

        @NonNull @Schema(description = "Without the sign in front")
        String name,

        @Schema(name = "private", requiredMode = Schema.RequiredMode.REQUIRED) @JsonProperty("private")
        boolean restricted,

        @Nullable
        @Schema(description = "When Hephaestus last compared its messages with Slack; absent before the first time")
        Instant updatedAt,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "False if older messages of the monitored period are known to be missing")
        boolean complete) {

    static SlackChannelDTO from(SlackMonitoredChannel channel, boolean restricted) {
        return new SlackChannelDTO(
                channel.getId().toString(),
                Objects.requireNonNullElse(channel.getChannelName(), channel.getSlackChannelId()),
                restricted,
                channel.getHistorySyncedAt(),
                channel.getHistorySyncedAt() != null && channel.getHistoryGapTs() == null);
    }
}
