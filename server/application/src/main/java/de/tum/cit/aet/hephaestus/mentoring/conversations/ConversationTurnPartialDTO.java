package de.tum.cit.aet.hephaestus.mentoring.conversations;

import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** What Hephaestus is doing in a running turn, and the text it has written in the turn so far. Reasoning is never sent. */
@Schema(description = "What Hephaestus is doing in a running turn")
public record ConversationTurnPartialDTO(
        @NonNull Activity activity,

        @Schema(description = "The tool Hephaestus runs, while the activity is TOOL") @Nullable
        String tool,

        @Schema(
                description = "What Hephaestus is doing, in the developer's words, for example \"Reading your practice"
                        + " feedback…\"")
        @NonNull
        String stage,

        @Nullable LabelDTO stageLabel,

        @Schema(description = "The text Hephaestus has written in this turn so far") @NonNull
        String text) {

    public enum Activity {
        THINKING,
        WRITING,
        TOOL,
    }
}
