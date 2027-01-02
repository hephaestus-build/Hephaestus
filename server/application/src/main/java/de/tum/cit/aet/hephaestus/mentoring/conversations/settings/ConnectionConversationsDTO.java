package de.tum.cit.aet.hephaestus.mentoring.conversations.settings;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import org.jspecify.annotations.Nullable;

@Schema(description = "Whether Hephaestus takes part in the conversations of one connection")
public record ConnectionConversationsDTO(
        @Schema(
                description =
                        "Conversations that everybody who can read the work or the channel can read. Absent when the"
                                + " tool has none")
        @Nullable
        ConnectionSwitchDTO sharedConversations,

        @Schema(description = "Direct messages. Absent when the tool has none") @Nullable
        ConnectionSwitchDTO privateConversations) {
    @Schema(description = "One switch of a connection")
    public record ConnectionSwitchDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "The value of the connection itself")
            boolean enabled,

            @Schema(
                    description =
                            "The higher level that is off, so the value has no effect. Absent when each of them is on")
            @Nullable
            SwitchLevel offAbove) {}
}
