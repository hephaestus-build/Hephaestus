package de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** To activate asks for the consent of the channel; only its confirmed announcement starts the reading. */
@Schema(description = "Activate, pause or resume a channel")
public record UpdateConnectionChannelRequestDTO(
        @NonNull @NotNull @Schema(description = "The consent that an admin asks for")
        ConnectionChannelConsentTarget consent,

        @Nullable @Size(max = 2000) @Schema(description = "Optional text that is kept in the history of the consent")
        String reason) {}
