package de.tum.cit.aet.hephaestus.mentor.plan;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A published plan as a person sees it. It does not say who the plan is for. */
record OwnMentoringPlanDTO(
        @NonNull UUID id,
        @NonNull PlanDocument plan,

        @NonNull
        @Schema(description = "Your dates and your changes for each milestone of the plan, in the order of the plan")
        List<OwnMilestoneDTO> ownMilestones,

        @Schema(description = "The person whom you can ask about the plan") @Nullable
        String contactName,

        @Schema(requiredMode = RequiredMode.REQUIRED, description = "True when you are that person")
        boolean youAreContact,

        @Schema(requiredMode = RequiredMode.REQUIRED) boolean inAudience,
        @Schema(requiredMode = RequiredMode.REQUIRED) int publishedVersion,
        @Schema(requiredMode = RequiredMode.REQUIRED) boolean homeNew) {

    @Schema(name = "OwnMilestone")
    record OwnMilestoneDTO(
            @NonNull @Schema(description = "The key of the milestone")
            String milestone,

            @NonNull
            @Schema(implementation = String.class, example = "2027-01-15", description = "The date of the plan")
            LocalDate planDate,

            @NonNull
            @Schema(
                    implementation = String.class,
                    example = "2027-01-18",
                    description = "Your date: the date of the plan and your days later")
            LocalDate date,

            @Schema(requiredMode = RequiredMode.REQUIRED) int daysLater,
            @NonNull OwnMilestoneStatus status,

            @Schema(description = "When you marked it as done") @Nullable
            Instant doneAt) {}
}
