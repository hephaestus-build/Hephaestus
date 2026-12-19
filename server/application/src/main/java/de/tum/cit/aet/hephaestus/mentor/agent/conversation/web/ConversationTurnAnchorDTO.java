package de.tum.cit.aet.hephaestus.mentor.agent.conversation.web;

import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationAnchors;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "Team evidence that the developer attaches to a question, by reference")
public record ConversationTurnAnchorDTO(
        @NotNull ConversationAnchors.@NonNull Kind kind,

        @NotNull
        @Size(max = ConversationAnchors.MAX_ID_LENGTH)
        @Schema(
                description = "WORK_ITEM: the team item's id. ELEMENT: the element's id in the version's snapshot."
                        + " OBSERVATION: the observation's id.")
        @NonNull
        String id,

        @NotNull
        @Size(max = 64)
        @Schema(
                description = "WORK_ITEM and ELEMENT: the submitted version's id. OBSERVATION: the observation's id"
                        + " again.")
        @NonNull
        String revision,

        @Schema(description = "The team of the work, in this workspace") @Nullable
        UUID teamId) {

    ConversationAnchors.Anchor anchor() {
        return new ConversationAnchors.Anchor(kind, id, revision, teamId);
    }
}
