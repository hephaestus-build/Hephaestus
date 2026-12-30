package de.tum.cit.aet.hephaestus.mentor.integrations.slack.channel;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.jspecify.annotations.NonNull;

/** Names each channel, so that the notice goes only where the admin saw that it goes. */
@Schema(description = "The channels that get the notice about who can read them")
public record PostSlackReadersNoticeRequestDTO(
        @NonNull
        @NotEmpty
        @Size(max = 1000)
        @Schema(description = "Slack channel IDs", requiredMode = Schema.RequiredMode.REQUIRED)
        List<@NonNull @NotBlank @Size(max = 32) String> slackChannelIds) {}
