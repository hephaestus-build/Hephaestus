package de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(description = "The channels to include in what a Slack connection reads")
public record IncludeChannelsRequestDTO(
        @NonNull @NotNull @Size(min = 1, max = 20) List<@NotNull @Valid ChannelToIncludeDTO> channels) {

    @Schema(description = "One channel to include")
    public record ChannelToIncludeDTO(
            @NonNull
            @NotNull
            @Size(max = 32)
            @Pattern(regexp = "^[CG][A-Z0-9]{8,}$")
            @Schema(description = "ID of the channel in Slack")
            String nativeId) {}
}
