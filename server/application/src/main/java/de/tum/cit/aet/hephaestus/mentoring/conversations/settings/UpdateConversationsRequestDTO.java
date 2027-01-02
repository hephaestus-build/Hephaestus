package de.tum.cit.aet.hephaestus.mentoring.conversations.settings;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

@Schema(description = "Turn conversations on or off. A field that is absent stays as it is")
public record UpdateConversationsRequestDTO(
        @Nullable Boolean sharedConversations, @Nullable Boolean privateConversations) {
    @Nullable
    Boolean of(Conversations which) {
        return which == Conversations.SHARED ? sharedConversations : privateConversations;
    }
}
