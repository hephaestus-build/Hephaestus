package de.tum.cit.aet.hephaestus.mentor.plan;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * What an admin sends. A revision is boxed: the HTTP mapper reads a missing primitive as zero, and a missing revision
 * must be a bad request, not a conflict. No draft is validated here, because a draft can be saved with problems.
 */
final class MentoringPlanRequests {
    private static final String ACCOUNT_ID = "[1-9][0-9]{0,17}";
    private static final String ACCOUNT_ID_MESSAGE = "Use a positive account ID.";

    private MentoringPlanRequests() {}

    record CreateMentoringPlanRequestDTO(@NonNull @NotNull PlanDocument draft) {}

    record SaveMentoringPlanDraftRequestDTO(
            @NonNull @NotNull Long revision,
            @NonNull @NotNull PlanDocument draft) {}

    record SetMentoringPlanStatusRequestDTO(
            @NonNull @NotNull Long revision,

            @NonNull @NotNull @Schema(description = "PUBLISHED or WITHDRAWN")
            MentoringPlanStatus status) {}

    record SetMentoringPlanAudienceRequestDTO(
            @NonNull @NotNull Long revision,
            @NonNull @NotNull PlanAudience audience,

            @NonNull
            @NotNull
            @Size(max = 500, message = "Name at most 500 people.")
            @Schema(description = "Everybody whom the plan is for. Leave it empty for the whole workspace")
            List<@NotNull @Pattern(regexp = ACCOUNT_ID, message = ACCOUNT_ID_MESSAGE) String> accountIds) {}

    record SetMentoringPlanContactRequestDTO(
            @NonNull @NotNull Long revision,

            @Nullable
            @Pattern(regexp = ACCOUNT_ID, message = ACCOUNT_ID_MESSAGE)
            @Schema(description = "Leave it out for no contact")
            String accountId) {}
}
