package de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(description = "The channels that a Slack connection can read and does not include")
public record AvailableChannelsDTO(@NonNull List<AvailableChannelDTO> channels) {

    @Schema(description = "A channel that an admin can include")
    public record AvailableChannelDTO(
            @NonNull @Schema(description = "ID of the channel in Slack")
            String nativeId,

            @NonNull String name,

            @Schema(
                    description = "Whether the channel is private; one appears only if Hephaestus was invited to it",
                    requiredMode = RequiredMode.REQUIRED)
            boolean privateChannel) {}
}
