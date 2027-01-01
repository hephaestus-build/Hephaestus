package de.tum.cit.aet.hephaestus.mentoring.conversations.web;

import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationSubjectDTO;
import de.tum.cit.aet.hephaestus.platform.web.Storable;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "A question to Hephaestus from the app")
public record ConversationTurnRequestDTO(
        @NotNull
        @Schema(
                description = "Chosen by the app for each message. Sending the same id again with the same text "
                        + "returns the first submission, so a retried request never asks twice. The "
                        + "same id with other text is refused (conversation-rejected).")
        @NonNull
        UUID requestId,

        @NotBlank
        @Storable
        @Schema(
                description = "The developer's words. Text with a character that cannot be stored, such as half of an"
                        + " emoji or a null character, is refused (400).")
        @NonNull
        String text,

        @Schema(description = "Ask in the thread on this top-level message; the first reply opens the thread") @Nullable
        UUID parentEntryId,

        @Valid
        @Schema(description = "The work, or the part of it, that the question is about. Absent when it is about none.")
        @Nullable
        ConversationSubjectDTO about) {}
