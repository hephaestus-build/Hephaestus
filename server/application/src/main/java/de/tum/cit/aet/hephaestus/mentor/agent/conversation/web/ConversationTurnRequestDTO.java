package de.tum.cit.aet.hephaestus.mentor.agent.conversation.web;

import de.tum.cit.aet.hephaestus.core.web.Storable;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationAnchors;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "A question to Hephaestus from the app")
public record ConversationTurnRequestDTO(
        @NotNull
        @Schema(
                description = "Chosen by the app for each message. Sending the same id again with the same text and "
                        + "attachments returns the first submission, so a retried request never asks twice. The "
                        + "same id with other text or attachments is refused (conversation-rejected).")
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

        @Size(max = 500)
        @Storable
        @Schema(description = "The page the developer asks from, for example \"Pull request #421 in acme/web\"")
        @Nullable
        String pageContext,

        @ArraySchema(
                arraySchema =
                        @Schema(
                                description = "Team evidence to answer from, in order: the team's work at one version"
                                        + " first, then at most eight elements of that version, then at most three"
                                        + " observations of that version. Any one that the developer cannot read now,"
                                        + " or an element id that the version does not hold, refuses the whole"
                                        + " question (conversation-rejected), and nothing is stored."),
                maxItems = ConversationAnchors.MAX)
        @Nullable
        List<@Valid ConversationTurnAnchorDTO> anchors) {}
