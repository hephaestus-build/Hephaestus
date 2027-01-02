package de.tum.cit.aet.hephaestus.plans.definitions;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A Mentoring Plan as the admins of its workspace see it. */
record MentoringPlanDTO(
        @NonNull UUID id,

        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Send it with each change of the plan")
        long revision,

        @NonNull PlanDocument draft,

        @NonNull @Schema(description = "What must change in the draft before it can be published")
        List<PlanCheck.Problem> problems,

        @NonNull MentoringPlanStatus status,

        @Schema(description = "The version that people see. Absent while the plan is not published") @Nullable
        Integer publishedVersion,

        @Schema(description = "When that version was published for the first time") @Nullable
        Instant publishedAt,

        @Schema(description = "The admin who published the plan last. Absent after that person is erased") @Nullable
        PlanPersonDTO publishedBy,

        @Schema(
                requiredMode = RequiredMode.REQUIRED,
                description = "True when the draft differs from the newest version, and when there is no version")
        boolean unpublishedChanges,

        @NonNull PlanAudience audience,

        @NonNull @Schema(description = "The people whom the plan is for. Empty when it is for the workspace")
        List<PlanPersonDTO> people,

        @Schema(description = "The person whom people can ask about the plan") @Nullable
        PlanPersonDTO contact) {

    @Schema(name = "MentoringPlanPerson")
    record PlanPersonDTO(@NonNull String accountId, @NonNull String name) {}
}
