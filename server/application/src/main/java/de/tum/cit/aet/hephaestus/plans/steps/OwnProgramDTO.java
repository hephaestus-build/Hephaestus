package de.tum.cit.aet.hephaestus.plans.steps;

import de.tum.cit.aet.hephaestus.plans.programs.ProgramDocument;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A published program as a person sees it. It does not say who the program is for. */
record OwnProgramDTO(
        @NonNull UUID id,
        @NonNull ProgramDocument program,

        @NonNull
        @Schema(description = "Your dates and your changes for each step of the program, in the order of the program")
        List<OwnStepDTO> ownSteps,

        @Schema(description = "The person whom you can ask about the program") @Nullable
        String contactName,

        @Schema(requiredMode = RequiredMode.REQUIRED, description = "True when you are that person")
        boolean youAreContact) {

    @Schema(name = "OwnStep")
    record OwnStepDTO(
            @NonNull @Schema(description = "The key of the step")
            String step,

            @NonNull
            @Schema(
                    implementation = String.class,
                    example = "2027-01-15",
                    description = "The due date in the program, counted for you")
            LocalDate originallyDueOn,

            @NonNull
            @Schema(
                    implementation = String.class,
                    example = "2027-01-18",
                    description = "Your due date: the one in the program and your days later")
            LocalDate dueOn,

            @Schema(requiredMode = RequiredMode.REQUIRED) int daysLater,
            @NonNull OwnStepStatus status,

            @Schema(
                    requiredMode = RequiredMode.REQUIRED,
                    description = "True when you left the step out. The status says what it was before and is again")
            boolean leftOut,

            @Schema(description = "When you marked it as done") @Nullable
            Instant doneAt) {}
}
