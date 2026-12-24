package de.tum.cit.aet.hephaestus.mentor.plan;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A published plan as a person sees it. It does not say who the plan is for. */
record OwnMentoringPlanDTO(
        @NonNull UUID id,
        @NonNull PlanDocument plan,

        @NonNull @Schema(description = "Your date for each milestone of the plan, in the order of the plan")
        List<OwnDateDTO> dates,

        @Schema(description = "The person whom you can ask about the plan") @Nullable
        String contactName,

        @Schema(requiredMode = RequiredMode.REQUIRED, description = "True when you are that person")
        boolean youAreContact) {

    @Schema(name = "OwnMilestoneDate")
    record OwnDateDTO(
            @NonNull @Schema(description = "The key of the milestone")
            String milestone,

            @NonNull @Schema(implementation = String.class, example = "2027-01-15")
            LocalDate date) {}
}
