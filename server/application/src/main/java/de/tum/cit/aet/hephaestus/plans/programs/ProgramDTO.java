package de.tum.cit.aet.hephaestus.plans.programs;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A Program as the admins of its workspace see it. */
record ProgramDTO(
        @NonNull UUID id,

        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Send it with each change of the program")
        long revision,

        @NonNull ProgramDocument draft,

        @NonNull @Schema(description = "What must change in the draft before it can be published")
        List<ProgramValidation.Problem> problems,

        @NonNull ProgramStatus status,

        @Schema(description = "The version that people see. Absent while the program is not published") @Nullable
        Integer publishedVersion,

        @Schema(description = "When that version was published for the first time") @Nullable
        Instant publishedAt,

        @Schema(description = "The admin who published the program last. Absent after that person is erased") @Nullable
        ProgramPersonDTO publishedBy,

        @Schema(
                requiredMode = RequiredMode.REQUIRED,
                description = "True when the draft differs from the newest version, and when there is no version")
        boolean unpublishedChanges,

        @NonNull ProgramAudience audience,

        @NonNull @Schema(description = "The people whom the program is for. Empty when it is for the workspace")
        List<ProgramPersonDTO> people,

        @Schema(description = "The person whom people can ask about the program") @Nullable
        ProgramPersonDTO contact) {

    @Schema(name = "ProgramPerson")
    record ProgramPersonDTO(
            @NonNull String accountId, @NonNull String name) {}
}
