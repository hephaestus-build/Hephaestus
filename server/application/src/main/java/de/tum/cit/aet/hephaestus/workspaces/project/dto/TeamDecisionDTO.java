package de.tum.cit.aet.hephaestus.workspaces.project.dto;

import de.tum.cit.aet.hephaestus.workspaces.project.TeamDecisionState;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(
        description = "The current decision of a team project about one problem of its work. A later decision about the"
                + " problem replaces it and names its id")
public record TeamDecisionDTO(
        @Schema(description = "This decision. A decision that replaces it names this id") @NonNull
        UUID id,

        @Schema(description = "The first decision about the problem. Every later decision about it keeps this id")
        @NonNull
        UUID chainId,

        @NonNull TeamDecisionState state,

        @Schema(description = "The words of the member who recorded the decision. Null when they wrote none") @Nullable
        String note,

        @NonNull Instant decidedAt,

        @Schema(description = "Who recorded the decision. Null when that person's account is erased") @Nullable
        TeamDecisionAuthorDTO author,

        @Schema(
                description = "The problem that the decision is about. Null when you cannot read it now, for example"
                        + " because its version was withdrawn or ended. The decision itself stays")
        @Nullable
        TeamDecisionProblemDTO problem) {}
