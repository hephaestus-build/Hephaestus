package de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "What happened to each channel of a request to include some, in the order of the request")
public record IncludedChannelsDTO(@NonNull List<IncludedChannelDTO> results) {

    @Schema(description = "One channel of the request, included or refused")
    public record IncludedChannelDTO(
            @NonNull @Schema(description = "ID of the channel in Slack")
            String nativeId,

            @Nullable @Schema(description = "The included channel; absent if it was refused")
            ConnectionChannelDTO channel,

            @Nullable @Schema(description = "Why it was refused, in one sentence; absent if it is included")
            String refusal) {}
}
