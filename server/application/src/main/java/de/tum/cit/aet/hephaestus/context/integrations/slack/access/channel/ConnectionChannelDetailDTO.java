package de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(description = "One channel of a Slack connection, and what its end does")
public record ConnectionChannelDetailDTO(
        @NonNull ConnectionChannelDTO channel, @NonNull ChannelEndingDTO ending) {

    @Schema(description = "What the end of a channel removes and keeps")
    public record ChannelEndingDTO(
            @NonNull @Schema(description = "Codes of the types of work that are removed from Hephaestus")
            List<String> removes,

            @NonNull @Schema(description = "What stays, in sentences")
            List<String> keeps) {}
}
