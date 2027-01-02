package de.tum.cit.aet.hephaestus.plans.programs;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.jspecify.annotations.NonNull;

/**
 * What an admin sends. A revision is boxed: the HTTP mapper reads a missing primitive as zero, and a missing revision
 * must be a bad request, not a conflict. No draft is validated here, because a draft can be saved with problems.
 */
final class ProgramRequests {
    private static final String ACCOUNT_ID = "[1-9][0-9]{0,17}";
    private static final String ACCOUNT_ID_MESSAGE = "Use a positive account ID.";

    private ProgramRequests() {}

    record CreateProgramRequestDTO(@NonNull @NotNull ProgramDocument draft) {}

    record SaveProgramDraftRequestDTO(
            @NonNull @NotNull Long revision,
            @NonNull @NotNull ProgramDocument draft) {}

    record SetProgramStatusRequestDTO(
            @NonNull @NotNull Long revision,

            @NonNull @NotNull @Schema(description = "PUBLISHED or WITHDRAWN")
            ProgramStatus status) {}

    record SetProgramAudienceRequestDTO(
            @NonNull @NotNull Long revision,
            @NonNull @NotNull ProgramAudience audience,

            @NonNull
            @NotNull
            @Size(max = 500, message = "Name at most 500 people.")
            @Schema(description = "Everybody whom the program is for. Leave it empty for the whole workspace")
            List<@NotNull @Pattern(regexp = ACCOUNT_ID, message = ACCOUNT_ID_MESSAGE) String> accountIds) {}

    record SetProgramContactRequestDTO(
            @NonNull @NotNull Long revision,

            @NonNull @NotNull @Pattern(regexp = ACCOUNT_ID, message = ACCOUNT_ID_MESSAGE)
            String accountId) {}
}
