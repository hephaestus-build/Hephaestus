package de.tum.cit.aet.hephaestus.mentor.slack.preferences;

import jakarta.validation.constraints.NotNull;

public record UpdateSlackUserPreferencesRequestDTO(
        @NotNull(message = "channelMessagesAllowed must not be null")
        Boolean channelMessagesAllowed) {}
