package de.tum.cit.aet.hephaestus.context.integrations.slack.access.preferences;

import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.Nullable;

public record UpdateSlackUserPreferencesRequestDTO(
        @NotNull(message = "channelMessagesAllowed must not be null")
        Boolean channelMessagesAllowed,

        @Nullable String bindingRevision) {}
