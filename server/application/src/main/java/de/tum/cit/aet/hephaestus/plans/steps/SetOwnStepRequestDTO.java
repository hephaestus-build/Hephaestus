package de.tum.cit.aet.hephaestus.plans.steps;

import de.tum.cit.aet.hephaestus.plans.programs.ProgramDocument;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import org.jspecify.annotations.NonNull;

/** Everything that a person says about one step. It replaces what they said before. */
record SetOwnStepRequestDTO(
        @NonNull @NotNull OwnStepStatus status,

        // A boolean would read a missing field as false, and the step would come back without a word.
        @NonNull
        @NotNull
        @Schema(
                description =
                        "True leaves the step out for you. It keeps the status, so a step that you bring back is as done as before")
        Boolean leftOut,

        // An int would read a missing number as zero, and 2.9 as 2.
        @NonNull
        @NotNull
        @Min(value = 0, message = "Use 0 or more days later.")
        @Max(value = LONGEST, message = "Move a step at most 365 days later.")
        @Digits(integer = Integer.MAX_VALUE, fraction = 0, message = ProgramDocument.WHOLE_DAYS)
        @Schema(description = "How many days after its due date you want to reach it. 0 keeps the due date")
        BigDecimal daysLater) {
    static final int LONGEST = 365;
}
