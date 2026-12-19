package de.tum.cit.aet.hephaestus.mentor.conversation;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** One piece of team evidence that the person attached to a question, as they may read it now. */
@Schema(description = "Team evidence attached to a question, as the person may read it now")
public record ConversationAnchorUseDTO(
        ConversationAnchors.@NonNull Kind kind,

        @Schema(
                description = "The version's title, the element's label or the observation's practice; absent when it"
                        + " is not available, or for a version without a title")
        @Nullable
        String label,

        @Schema(
                description = "False when the person cannot read it now: the version ended, the work or the team was"
                        + " removed, or the person is no longer in the team. The app then shows no part of it.",
                requiredMode = RequiredMode.REQUIRED)
        boolean available) {

    static ConversationAnchorUseDTO of(ConversationAnchors.Checked checked) {
        return new ConversationAnchorUseDTO(checked.kind(), checked.label(), checked.available());
    }
}
