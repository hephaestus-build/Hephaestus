package de.tum.cit.aet.hephaestus.mentor.conversation;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;
import org.jspecify.annotations.NonNull;

/**
 * What Hephaestus used for one answer (ADR 0157 decision 8), from what its turn stored and from the sources that its
 * attempt recorded. Every turn also reads the conversation before it answers, and the page that the person asked from,
 * if any, so the app says that in a fixed line.
 */
@Schema(description = "What Hephaestus opened for one answer, and what it could not open")
public record ConversationAnswerUseDTO(
        @Schema(
                description =
                        "False when the turn stored no record of what it did. The app then says that Hephaestus did"
                                + " not record what the answer used.",
                requiredMode = RequiredMode.REQUIRED)
        boolean recorded,

        @Schema(description = "What the turn opened, in the order of its first use") @NonNull
        List<ConversationUsedSourceDTO> read,

        @Schema(description = "What the turn tried to open and could not, or has no stored result for") @NonNull
        List<ConversationUsedSourceDTO> couldNotCheck,

        @Schema(
                description = "Whether a message of the answer links an observation, a problem or feedback",
                requiredMode = RequiredMode.REQUIRED)
        boolean cited,

        @Schema(
                description = "Whether the person asked from a page of the app, which the answer also read",
                requiredMode = RequiredMode.REQUIRED)
        boolean askedFromPage,

        @Schema(
                description = "The sources that the answer read, in the order of their first use, each once;"
                        + " empty when it read none")
        @NonNull
        List<ConversationAnswerRefDTO> refs,

        @Schema(
                description = "The team evidence the person attached to the question, in their order, each as the"
                        + " person may read it now. The answer read each one that was available when it ran. Empty"
                        + " when the person attached nothing.")
        @NonNull
        List<ConversationAnchorUseDTO> anchors) {

    /** A turn that stored no record of what it did. Its sources are recorded apart from its tool calls. */
    static ConversationAnswerUseDTO unrecorded(
            boolean cited, boolean askedFromPage, List<ConversationAnswerRefDTO> refs) {
        return new ConversationAnswerUseDTO(false, List.of(), List.of(), cited, askedFromPage, refs, List.of());
    }

    /** The same use, with the question's attachments as the person may read them now. */
    ConversationAnswerUseDTO withAnchors(List<ConversationAnchorUseDTO> attached) {
        return new ConversationAnswerUseDTO(
                recorded, read, couldNotCheck, cited, askedFromPage, refs, List.copyOf(attached));
    }
}
