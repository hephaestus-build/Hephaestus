package de.tum.cit.aet.hephaestus.conversation.dto;

import de.tum.cit.aet.hephaestus.core.web.OwnWords;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import tools.jackson.databind.annotation.JsonDeserialize;

@Schema(
        description =
                "A member's question to Hephaestus about a team review. The team reads it under the member's name")
public record AskTeamQuestionRequestDTO(
        @Schema(
                description = "A new id for each question. The same id and text again answers with the stored question,"
                        + " so a retried request never asks twice")
        @NonNull
        @NotNull
        UUID requestKey,

        @Schema(description = "The member's own words, stored as sent")
        @NonNull
        @NotNull(message = AskTeamQuestionRequestDTO.MISSING)
        @Size(max = AskTeamQuestionRequestDTO.MAX_TEXT_LENGTH, message = "Write at most 4000 characters.")
        @Pattern(regexp = "[\\s\\S]*\\S[\\s\\S]*", message = AskTeamQuestionRequestDTO.MISSING)
        @OwnWords(message = AskTeamQuestionRequestDTO.MISSING)
        @JsonDeserialize(using = OwnWords.Text.class)
        String text) {

    /** The database counts whole characters up to the same number, so it never refuses what this admits. */
    public static final int MAX_TEXT_LENGTH = 4000;

    static final String MISSING = "Write a question.";
}
