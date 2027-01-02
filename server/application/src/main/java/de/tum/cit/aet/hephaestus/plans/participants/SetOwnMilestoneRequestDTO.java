package de.tum.cit.aet.hephaestus.plans.participants;

import de.tum.cit.aet.hephaestus.plans.definitions.PlanDocument;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import org.jspecify.annotations.NonNull;

/** Everything that a person says about one milestone. It replaces what they said before. */
public record SetOwnMilestoneRequestDTO(
        @NonNull @NotNull OwnMilestoneStatus status,

        // An int would read a missing number as zero, and 2.9 as 2.
        @NonNull
        @NotNull
        @Min(value = 0, message = "Use 0 or more days later.")
        @Max(value = LONGEST, message = "Move a milestone at most 365 days later.")
        @Digits(integer = Integer.MAX_VALUE, fraction = 0, message = PlanDocument.WHOLE_DAYS)
        @Schema(description = "How many days after the date of the plan you want to reach it. 0 keeps that date")
        BigDecimal daysLater) {
    static final int LONGEST = 365;
}
