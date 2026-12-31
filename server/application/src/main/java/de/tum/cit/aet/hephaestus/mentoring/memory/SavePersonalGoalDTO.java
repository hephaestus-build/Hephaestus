package de.tum.cit.aet.hephaestus.mentoring.memory;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

public record SavePersonalGoalDTO(
        @NotNull @PositiveOrZero Long revision,
        @NotBlank @Size(max = PersonalGoal.MAX_WORDS_LENGTH) String words,

        @Schema(
                description = "The workspace whose private answers may use the goal, which the person must be a member"
                        + " of. Without one, no answer uses the goal.")
        @Nullable
        @Size(max = 64)
        String workspaceSlug) {}
